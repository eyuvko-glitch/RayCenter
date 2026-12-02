function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

async function sendTelegramMessage(env, text) {
  const cache = caches.default;
  const migrationKey = new Request("https://tech-control-relay.internal/__telegram_migrated_chat");
  const cachedMigration = await cache.match(migrationKey);
  let chatId = cachedMigration ? await cachedMigration.text() : env.CHAT_ID;

  const send = async (targetChatId) => {
    const response = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/sendMessage`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ chat_id: targetChatId, text }),
    });
    const result = await response.json().catch(() => ({}));
    return { response, result };
  };

  let outcome = await send(chatId);
  if ((!outcome.response.ok || !outcome.result.ok) && outcome.result.parameters?.migrate_to_chat_id) {
    chatId = String(outcome.result.parameters.migrate_to_chat_id);
    await cache.put(migrationKey, new Response(chatId, {
      headers: { "cache-control": "public, max-age=2592000" }
    }));
    outcome = await send(chatId);
  }
  return outcome;
}

function authorized(request, expected) {
  const supplied = request.headers.get("authorization") || "";
  const prefix = "Bearer ";
  if (!supplied.startsWith(prefix) || !expected) return false;
  const a = new TextEncoder().encode(supplied.slice(prefix.length));
  const b = new TextEncoder().encode(expected);
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}


function secretHeaderMatches(supplied, expected) {
  if (!expected) return false;
  const a = new TextEncoder().encode(supplied);
  const b = new TextEncoder().encode(expected);
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

function validTaskText(value, max) {
  const text = String(value || "").trim();
  return text.length > 0 && text.length <= max ? text : null;
}

async function handleTasks(request, env, url) {
  if (!env.DB) return json({ ok: false, error: "Не подключена база задач (D1)" }, 503);

  if (request.method === "GET" && url.pathname === "/api/tasks") {
    const columns = "id, title, description, object, assignee, due_at, priority, status, completion_note, created_at, updated_at, completed_at";
    const managerPin = request.headers.get("x-manager-pin") || "";
    if (managerPin) {
      if (!secretHeaderMatches(managerPin, env.TASK_MANAGER_PIN)) {
        return json({ ok: false, error: "Неверный PIN руководителя" }, 403);
      }
      const result = await env.DB.prepare(
        `SELECT ${columns} FROM tasks ORDER BY CASE status WHEN 'IN_PROGRESS' THEN 0 WHEN 'NEW' THEN 1 WHEN 'DONE' THEN 2 ELSE 3 END, due_at ASC`
      ).all();
      return json({ ok: true, tasks: result.results || [] });
    }
    const employee = String(url.searchParams.get("employee") || "").trim();
    if (!employee || employee.length > 120) return json({ ok: false, error: "Укажите ФИО сотрудника" }, 400);
    const result = await env.DB.prepare(
      `SELECT ${columns} FROM tasks WHERE assignee = ? ORDER BY CASE status WHEN 'IN_PROGRESS' THEN 0 WHEN 'NEW' THEN 1 WHEN 'DONE' THEN 2 ELSE 3 END, due_at ASC`
    ).bind(employee).all();
    return json({ ok: true, tasks: result.results || [] });
  }

  if (request.method !== "POST") return json({ ok: false, error: "Not found" }, 404);
  const incoming = await request.json();

  if (url.pathname === "/api/tasks/create") {
    if (!secretHeaderMatches(request.headers.get("x-manager-pin") || "", env.TASK_MANAGER_PIN)) {
      return json({ ok: false, error: "Создавать задачи может только руководитель" }, 403);
    }
    const title = validTaskText(incoming.title, 160);
    const description = String(incoming.description || "").trim().slice(0, 4000);
    const object = String(incoming.object || "").trim();
    const assignee = validTaskText(incoming.assignee, 120);
    const dueAt = String(incoming.due_at || "").trim();
    const priority = String(incoming.priority || "NORMAL");
    const allowedObjects = ["ОРВХ", "ЭЛ70", "ЭЛ19"];
    const allowedPriorities = ["LOW", "NORMAL", "HIGH", "URGENT"];
    if (!title || !assignee || !allowedObjects.includes(object) ||
        !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(dueAt) || !allowedPriorities.includes(priority)) {
      return json({ ok: false, error: "Проверьте название, объект, исполнителя, срок и приоритет" }, 400);
    }
    const id = crypto.randomUUID();
    const now = new Date().toISOString();
    await env.DB.prepare(
      "INSERT INTO tasks (id, title, description, object, assignee, due_at, priority, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'NEW', ?, ?)"
    ).bind(id, title, description, object, assignee, dueAt, priority, now, now).run();
    return json({ ok: true, task_id: id });
  }

  if (url.pathname === "/api/tasks/update") {
    const id = String(incoming.id || "").trim();
    const employee = String(incoming.employee || "").trim();
    const status = String(incoming.status || "").trim();
    const note = String(incoming.completion_note || "").trim().slice(0, 4000);
    if (!id || !employee || !["NEW", "IN_PROGRESS", "DONE"].includes(status)) {
      return json({ ok: false, error: "Некорректные данные задачи" }, 400);
    }
    const task = await env.DB.prepare("SELECT id, assignee, status FROM tasks WHERE id = ?").bind(id).first();
    if (!task) return json({ ok: false, error: "Задача не найдена" }, 404);
    if (task.assignee !== employee) return json({ ok: false, error: "Эта задача назначена другому сотруднику" }, 403);
    if (task.status === "DONE") return json({ ok: false, error: "Выполненная задача уже закрыта" }, 409);
    const now = new Date().toISOString();
    await env.DB.prepare(
      "UPDATE tasks SET status = ?, completion_note = ?, updated_at = ?, completed_at = ? WHERE id = ? AND assignee = ?"
    ).bind(status, note, now, status === "DONE" ? now : null, id, employee).run();
    return json({ ok: true, task_id: id });
  }

  return json({ ok: false, error: "Not found" }, 404);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === "GET" && url.pathname === "/health") {
      return json({ ok: true, service: "tech-control-relay" });
    }
    // Диагностический маршрут: проверяет быстрый возврат HTTP-ответа без Telegram и D1.
    if (request.method === "GET" && url.pathname === "/api/ping") {
      return json({ ok: true, service: "tech-control-relay", test: "ping" });
    }
    if (url.pathname.startsWith("/api/tasks")) {
      if (!authorized(request, env.APP_KEY)) {
        return json({ ok: false, error: "Неверный ключ доступа" }, 401);
      }
      try { return await handleTasks(request, env, url); }
      catch (error) {
        return json({ ok: false, error: error instanceof Error ? error.message : "Ошибка работы с задачами" }, 500);
      }
    }

    if (request.method !== "POST" || !["/api/report", "/api/attendance"].includes(url.pathname)) {
      return json({ ok: false, error: "Not found" }, 404);
    }
    if (!authorized(request, env.APP_KEY)) {
      return json({ ok: false, error: "Неверный ключ доступа" }, 401);
    }
    if (!env.BOT_TOKEN || !env.CHAT_ID) {
      return json({ ok: false, error: "Сервер не настроен: отсутствуют BOT_TOKEN или CHAT_ID" }, 500);
    }

    try {
      const incoming = await request.json();

      if (url.pathname === "/api/attendance") {
        const requestId = String(incoming.request_id || "").trim();
        const employee = String(incoming.employee || "").trim();
        const object = String(incoming.object || "").trim();
        const event = String(incoming.event || "").trim();
        const time = String(incoming.time || "").trim();
        if (!requestId || requestId.length > 80 || !employee || !object || !["arrival", "departure"].includes(event) || !/^([01]\d|2[0-3]):[0-5]\d$/.test(time)) {
          return json({ ok: false, error: "Некорректные данные отметки рабочего времени" }, 400);
        }
        const cache = caches.default;
        const cacheKey = new Request(`${url.origin}/__attendance/${encodeURIComponent(requestId)}`, { method: "GET" });
        const cached = await cache.match(cacheKey);
        if (cached) return new Response(cached.body, cached);

        const date = new Intl.DateTimeFormat("ru-RU", {
          timeZone: "Asia/Almaty", day: "2-digit", month: "2-digit", year: "numeric"
        }).format(new Date());
        const isArrival = event === "arrival";
        const text = [
          isArrival ? "🟢 ПРИХОД НА РАБОТУ" : "🔴 УХОД С РАБОТЫ",
          isArrival ? "#ПриходНаРаботу" : "#УходСРаботы",
          `Сотрудник: ${employee}`,
          `Объект: ${object}`,
          `Дата: ${date}`,
          `Время: ${time}`
        ].join("\n");
        const { response: telegramResponse, result: telegramResult } = await sendTelegramMessage(env, text);
        if (!telegramResponse.ok || !telegramResult.ok) {
          return json({ ok: false, error: telegramResult.description || `Telegram API HTTP ${telegramResponse.status}` }, 502);
        }
        const result = { ok: true, request_id: requestId };
        // Сохраняем успешную отметку до отправки подтверждения приложению — как в рабочей версии Worker.
        await cache.put(cacheKey, new Response(JSON.stringify(result), {
          status: 200, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "public, max-age=86400" }
        }));
        return json(result);
      }

      const requestId = String(incoming.request_id || "").trim();
      const reportText = String(incoming.report_text || "").trim();

      if (!requestId || requestId.length > 80) {
        return json({ ok: false, error: "Нет идентификатора отчёта. Обновите приложение." }, 400);
      }
      if (!reportText) return json({ ok: false, error: "Пустой отчёт" }, 400);
      if (reportText.length > 12000) {
        return json({ ok: false, error: "Отчёт слишком длинный" }, 413);
      }

      // Keep successful report IDs for 24 hours to prevent duplicate posts
      // when the phone retries after a temporary network interruption.
      const cache = caches.default;
      const cacheKey = new Request(`${url.origin}/__sent_report/${encodeURIComponent(requestId)}`, { method: "GET" });
      const cached = await cache.match(cacheKey);
      if (cached) return new Response(cached.body, cached);

      const { response: telegramResponse, result: telegramResult } = await sendTelegramMessage(env, reportText);
      if (!telegramResponse.ok || !telegramResult.ok) {
        return json({
          ok: false,
          error: telegramResult.description || `Telegram API HTTP ${telegramResponse.status}`,
        }, 502);
      }

      const result = { ok: true, request_id: requestId };
      await cache.put(cacheKey, new Response(JSON.stringify(result), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=86400",
        },
      }));
      return json(result);
    } catch (error) {
      return json({
        ok: false,
        error: error instanceof Error ? error.message : "Внутренняя ошибка сервера",
      }, 502);
    }
  },
};
