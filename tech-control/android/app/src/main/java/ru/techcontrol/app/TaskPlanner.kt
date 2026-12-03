package ru.techcontrol.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar
import java.util.concurrent.TimeUnit

@Composable
internal fun TaskPlannerScreen(
    endpoint: String,
    appKey: String,
    employee: String,
    managerPin: String
) {
    var tasks by remember { mutableStateOf(listOf<JSONObject>()) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var objectName by remember { mutableStateOf("ОРВХ") }
    var assignee by remember { mutableStateOf("") }
    var dueAt by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf("NORMAL") }
    var noteByTask by remember { mutableStateOf(mapOf<String, String>()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Нажмите «Обновить», чтобы загрузить задачи.") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val canCreate = !loading && endpoint.startsWith("https://") && appKey.isNotBlank() &&
        managerPin.isNotBlank() && title.isNotBlank() && assignee.isNotBlank() && dueAt.isNotBlank()
    val missingFields = buildList {
        if (title.isBlank()) add("название")
        if (assignee.isBlank()) add("ФИО исполнителя")
        if (dueAt.isBlank()) add("срок")
        if (!endpoint.startsWith("https://")) add("HTTPS-адрес сервера")
        if (appKey.isBlank()) add("ключ доступа")
        if (managerPin.isBlank()) add("PIN руководителя")
    }

    fun refresh() {
        if (endpoint.isBlank() || appKey.isBlank() || employee.isBlank()) {
            message = "Сначала заполните ФИО, адрес сервера и ключ доступа в настройках."
            return
        }
        loading = true
        scope.launch {
            try {
                tasks = withContext(Dispatchers.IO) {
                    PlannerApi(endpoint, appKey).list(employee, managerPin)
                }
                message = "Список обновлён."
            } catch (e: Exception) {
                message = "Не удалось загрузить задачи: " + (e.message ?: "ошибка")
            } finally {
                loading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Планировщик задач", style = MaterialTheme.typography.titleLarge)
        Text(
            if (managerPin.isNotBlank()) "Режим руководителя: доступны все задачи и создание новых."
            else "Показаны задачи, назначенные сотруднику: " + employee,
            style = MaterialTheme.typography.bodySmall
        )
        Button(
            onClick = { refresh() },
            enabled = !loading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (loading) "Загрузка…" else "Обновить список задач")
        }

        if (managerPin.isNotBlank()) {
            HorizontalDivider()
            Text("Новая задача", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Название задачи") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Описание") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2
            )
            Text("Объект")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ОРВХ", "ЭЛ70", "ЭЛ19").forEach { item ->
                    FilterChip(
                        selected = objectName == item,
                        onClick = { objectName = item },
                        label = { Text(item) }
                    )
                }
            }
            OutlinedTextField(
                value = assignee,
                onValueChange = { assignee = it },
                label = { Text("ФИО назначенного сотрудника") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedButton(
                onClick = {
                    val now = Calendar.getInstance()
                    DatePickerDialog(
                        context,
                        { _, year, month, day ->
                            val selected = Calendar.getInstance().apply {
                                set(Calendar.YEAR, year)
                                set(Calendar.MONTH, month)
                                set(Calendar.DAY_OF_MONTH, day)
                            }
                            TimePickerDialog(
                                context,
                                { _, hour, minute ->
                                    selected.set(Calendar.HOUR_OF_DAY, hour)
                                    selected.set(Calendar.MINUTE, minute)
                                    selected.set(Calendar.SECOND, 0)
                                    selected.set(Calendar.MILLISECOND, 0)
                                    dueAt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US)
                                        .format(selected.time)
                                },
                                17, 0, true
                            ).show()
                        },
                        now.get(Calendar.YEAR),
                        now.get(Calendar.MONTH),
                        now.get(Calendar.DAY_OF_MONTH)
                    ).apply {
                        datePicker.minDate = System.currentTimeMillis() - 86400000L
                    }.show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (dueAt.isBlank()) "Выбрать дату и время срока" else "Изменить срок")
            }
            Text(
                if (dueAt.isBlank()) "Срок не выбран" else "Срок: " + dueAt.replace("T", " "),
                style = MaterialTheme.typography.bodySmall
            )
            Text("Приоритет")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("LOW" to "Низкий", "NORMAL" to "Обычный", "HIGH" to "Высокий", "URGENT" to "Срочный").forEach { item ->
                    FilterChip(
                        selected = priority == item.first,
                        onClick = { priority = item.first },
                        label = { Text(item.second) }
                    )
                }
            }
            Button(
                onClick = {
                    loading = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                PlannerApi(endpoint, appKey).create(
                                    managerPin, title.trim(), description.trim(), objectName,
                                    assignee.trim(), dueAt.trim(), priority
                                )
                            }
                            title = ""
                            description = ""
                            assignee = ""
                            message = "Задача создана."
                            refresh()
                        } catch (e: Exception) {
                            message = "Не удалось создать задачу: " + (e.message ?: "ошибка")
                            loading = false
                        }
                    }
                },
                enabled = canCreate,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Создать задачу и назначить") }
            if (!canCreate && !loading) {
                Text("Для создания заполните: " + missingFields.joinToString(", ") + ".",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }

        HorizontalDivider()
        Text(if (managerPin.isNotBlank()) "Все задачи" else "Мои задачи", style = MaterialTheme.typography.titleMedium)
        if (tasks.isEmpty()) {
            Text("Задачи не загружены или список пуст.", style = MaterialTheme.typography.bodySmall)
        }
        tasks.forEach { task ->
            val id = task.optString("id")
            val status = task.optString("status", "NEW")
            val completed = status == "DONE"
            val due = task.optString("due_at")
            val isOverdue = !completed && due.isNotBlank() &&
                due.replace("T", " ") < java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                    .format(java.util.Date())
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(task.optString("title"), style = MaterialTheme.typography.titleMedium)
                    Text(task.optString("object") + " · " + task.optString("assignee"), style = MaterialTheme.typography.bodySmall)
                    Text("Срок: " + due.replace("T", " "), style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Статус: " + when {
                            completed -> "Выполнена"
                            isOverdue -> "Просрочена"
                            status == "IN_PROGRESS" -> "В работе"
                            else -> "Новая"
                        } + " · Приоритет: " + when (task.optString("priority")) {
                            "URGENT" -> "Срочный"
                            "HIGH" -> "Высокий"
                            "LOW" -> "Низкий"
                            else -> "Обычный"
                        },
                        color = if (isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                    if (task.optString("description").isNotBlank()) Text(task.optString("description"))
                    if (!completed && managerPin.isBlank()) {
                        OutlinedTextField(
                            value = noteByTask[id] ?: "",
                            onValueChange = { noteByTask = noteByTask + (id to it) },
                            label = { Text("Комментарий / результат выполнения") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !loading && status != "IN_PROGRESS",
                                onClick = { updateTask(scope, id, employee, "IN_PROGRESS", noteByTask[id] ?: "", endpoint, appKey, { loading = it }, { message = it }, { refresh() }) },
                                modifier = Modifier.weight(1f)
                            ) { Text("В работу") }
                            Button(
                                enabled = !loading,
                                onClick = { updateTask(scope, id, employee, "DONE", noteByTask[id] ?: "", endpoint, appKey, { loading = it }, { message = it }, { refresh() }) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Выполнено") }
                        }
                    } else if (task.optString("completion_note").isNotBlank()) {
                        Text("Отчёт: " + task.optString("completion_note"))
                    }
                }
            }
        }
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
}

private fun updateTask(
    scope: CoroutineScope,
    id: String,
    employee: String,
    status: String,
    note: String,
    endpoint: String,
    appKey: String,
    setLoading: (Boolean) -> Unit,
    setMessage: (String) -> Unit,
    refresh: () -> Unit
) {
    setLoading(true)
    scope.launch {
        try {
            withContext(Dispatchers.IO) {
                PlannerApi(endpoint, appKey).update(id, employee, status, note)
            }
            setMessage(if (status == "DONE") "Задача отмечена выполненной." else "Задача взята в работу.")
            refresh()
        } catch (e: Exception) {
            setMessage("Ошибка обновления: " + (e.message ?: "ошибка"))
            setLoading(false)
        }
    }
}

private class PlannerApi(private val endpoint: String, private val appKey: String) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private fun request(path: String): Request.Builder = Request.Builder()
        .url(endpoint.trimEnd('/') + path)
        .header("Authorization", "Bearer " + appKey)

    private fun parse(response: okhttp3.Response): JSONObject {
        val raw = response.body?.string().orEmpty()
        val data = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        if (!response.isSuccessful || !data.optBoolean("ok", false)) {
            throw IllegalStateException(data.optString("error").ifBlank { "HTTP " + response.code })
        }
        return data
    }

    fun list(employee: String, managerPin: String): List<JSONObject> {
        val url = endpoint.trimEnd('/') + "/api/tasks?employee=" + URLEncoder.encode(employee, "UTF-8")
        val builder = Request.Builder().url(url).header("Authorization", "Bearer " + appKey)
        if (managerPin.isNotBlank()) builder.header("X-Manager-Pin", managerPin)
        val data = NetworkDiagnostics.execute(client, builder.get().build()) { parse(it) }
        val array = data.optJSONArray("tasks") ?: JSONArray()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    fun create(pin: String, title: String, description: String, objectName: String, assignee: String, dueAt: String, priority: String) {
        val body = JSONObject().apply {
            put("title", title)
            put("description", description)
            put("object", objectName)
            put("assignee", assignee)
            put("due_at", dueAt)
            put("priority", priority)
        }
        val req = request("/api/tasks/create").header("X-Manager-Pin", pin)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        NetworkDiagnostics.execute(client, req) { parse(it) }
    }

    fun update(id: String, employee: String, status: String, note: String) {
        val body = JSONObject().apply {
            put("id", id)
            put("employee", employee)
            put("status", status)
            put("completion_note", note)
        }
        val req = request("/api/tasks/update")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        NetworkDiagnostics.execute(client, req) { parse(it) }
    }
}
