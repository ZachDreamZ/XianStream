-- XianStream RSI Collector D1 Schema (Cloudflare D1 / SQLite)
-- Zero PII: stores only build-tagged anonymized friction counters and user-submitted feedback.

CREATE TABLE IF NOT EXISTS rsi_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  received_at INTEGER NOT NULL,
  app TEXT NOT NULL,
  build TEXT NOT NULL,
  code INTEGER NOT NULL,
  ed TEXT NOT NULL,
  api INTEGER NOT NULL,
  anon_id TEXT NOT NULL,
  session_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  event_type TEXT NOT NULL,
  t_sec REAL NOT NULL,
  props_json TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_rsi_events_time ON rsi_events (received_at);
CREATE INDEX IF NOT EXISTS idx_rsi_events_build ON rsi_events (build, event_type);

CREATE TABLE IF NOT EXISTS rsi_feedback (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  received_at INTEGER NOT NULL,
  app TEXT NOT NULL,
  build TEXT NOT NULL,
  code INTEGER NOT NULL,
  ed TEXT NOT NULL,
  api INTEGER NOT NULL,
  category TEXT NOT NULL,
  source_tag TEXT NOT NULL,
  message TEXT NOT NULL,
  diag_json TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_rsi_feedback_time ON rsi_feedback (received_at);
CREATE INDEX IF NOT EXISTS idx_rsi_feedback_build ON rsi_feedback (build, category);
