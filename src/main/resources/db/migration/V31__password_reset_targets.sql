-- Fail closed: no pre-existing in-flight request may be guessed to belong to FARM.
CREATE TEMPORARY TABLE password_migration_guard (in_flight INT NOT NULL CHECK (in_flight = 0));
INSERT INTO password_migration_guard
SELECT COUNT(*) FROM password_reset_requests p JOIN change_request c
ON c.change_request_id=p.change_request_id WHERE c.status='PROCESSING';
DROP TABLE password_migration_guard;

ALTER TABLE password_reset_requests ADD COLUMN execution_phase VARCHAR(24) NOT NULL DEFAULT 'READY';
ALTER TABLE password_reset_requests ADD COLUMN rollback_hash VARCHAR(255) DEFAULT NULL;

CREATE TABLE password_reset_targets (
  password_reset_request_id BIGINT NOT NULL,
  server_name VARCHAR(16) NOT NULL,
  username VARCHAR(100) NOT NULL,
  state VARCHAR(16) NOT NULL,
  operation_id BIGINT DEFAULT NULL,
  job_id BIGINT DEFAULT NULL,
  started_at DATETIME(6) DEFAULT NULL,
  rollback_state VARCHAR(24) DEFAULT NULL,
  rollback_operation_id BIGINT DEFAULT NULL,
  rollback_job_id BIGINT DEFAULT NULL,
  rollback_started_at DATETIME(6) DEFAULT NULL,
  PRIMARY KEY (password_reset_request_id, server_name),
  CONSTRAINT fk_password_target_reset FOREIGN KEY (password_reset_request_id)
    REFERENCES password_reset_requests(password_reset_request_id)
);
