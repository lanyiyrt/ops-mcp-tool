-- v2.2 schema: a v1 database must be migrated offline, never upgraded by CREATE IF NOT EXISTS.
CREATE TABLE IF NOT EXISTS ops_inspection_submission (
 submission_id VARCHAR(64) PRIMARY KEY,
 scope_id VARCHAR(64) NOT NULL,
 subject VARCHAR(256) NOT NULL,
 business_user_id VARCHAR(256) NOT NULL,
 request_id VARCHAR(80) NOT NULL,
 task_id VARCHAR(64) NOT NULL UNIQUE,
 kind VARCHAR(16) NOT NULL,
 operation VARCHAR(32) NOT NULL,
 parent_task_id VARCHAR(64),
 request_hash VARCHAR(64),
 request_json CLOB NOT NULL,
 state VARCHAR(32) NOT NULL,
 receipt_json CLOB NOT NULL,
 origin VARCHAR(32) NOT NULL,
 created_at BIGINT NOT NULL,
 updated_at BIGINT NOT NULL,
 UNIQUE(scope_id,subject,request_id)
);
CREATE TABLE IF NOT EXISTS ops_inspection_mock_job (
 job_id VARCHAR(64) PRIMARY KEY,
 kind VARCHAR(16) NOT NULL,
 scope_id VARCHAR(64) NOT NULL,
 subject VARCHAR(256) NOT NULL,
 business_user_id VARCHAR(256) NOT NULL,
 payload_json CLOB NOT NULL
);