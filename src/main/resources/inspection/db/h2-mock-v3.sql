-- Local test substitutes only. Never initialize the original production database.
CREATE TABLE IF NOT EXISTS t_scheduled_task (
    task_id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(256) NOT NULL,
    inspection_items CLOB NOT NULL,
    cron_expression VARCHAR(256) NOT NULL,
    status VARCHAR(32) NOT NULL,
    send_mail CLOB NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_mock_schedule_owner ON t_scheduled_task(user_id,task_id);
CREATE TABLE IF NOT EXISTS mock_inspection_task (
    task_id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(256) NOT NULL,
    created_at BIGINT NOT NULL,
    ready_at BIGINT NOT NULL,
    outcome VARCHAR(32) NOT NULL,
    query_errors_left INTEGER NOT NULL DEFAULT 0,
    request_json CLOB NOT NULL
);
