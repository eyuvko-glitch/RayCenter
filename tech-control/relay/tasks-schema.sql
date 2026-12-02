CREATE TABLE IF NOT EXISTS tasks (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  description TEXT NOT NULL DEFAULT '',
  object TEXT NOT NULL CHECK (object IN ('ОРВХ', 'ЭЛ70', 'ЭЛ19')),
  assignee TEXT NOT NULL,
  due_at TEXT NOT NULL,
  priority TEXT NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
  status TEXT NOT NULL DEFAULT 'NEW' CHECK (status IN ('NEW', 'IN_PROGRESS', 'DONE')),
  completion_note TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  completed_at TEXT
);

CREATE INDEX IF NOT EXISTS idx_tasks_assignee_due
ON tasks (assignee, due_at);

CREATE INDEX IF NOT EXISTS idx_tasks_status_due
ON tasks (status, due_at);
