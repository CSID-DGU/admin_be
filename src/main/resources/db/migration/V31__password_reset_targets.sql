CREATE TABLE password_reset_targets (
  password_reset_request_id BIGINT NOT NULL,
  server_name VARCHAR(16) NOT NULL,
  username VARCHAR(100) NOT NULL,
  state VARCHAR(16) NOT NULL,
  operation_id BIGINT DEFAULT NULL,
  job_id BIGINT DEFAULT NULL,
  started_at DATETIME(6) DEFAULT NULL,
  PRIMARY KEY (password_reset_request_id, server_name),
  CONSTRAINT fk_password_target_reset FOREIGN KEY (password_reset_request_id)
    REFERENCES password_reset_requests(password_reset_request_id)
);
-- 기존 반영 중 작업은 FARM에 이미 등록되었으므로 새로 전송하지 않는다.
INSERT INTO password_reset_targets
  (password_reset_request_id, server_name, username, state, operation_id, job_id, started_at)
SELECT p.password_reset_request_id, 'FARM', u.ubuntu_username, 'WAITING',
       p.password_reset_request_id, p.job_id, c.updated_at
FROM password_reset_requests p JOIN users u ON u.user_id = p.user_id
JOIN change_request c ON c.change_request_id = p.change_request_id
WHERE c.status = 'PROCESSING';
