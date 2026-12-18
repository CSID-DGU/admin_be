ALTER TABLE home_cleanups ADD COLUMN server_name VARCHAR(16) NOT NULL DEFAULT 'FARM';
CREATE INDEX idx_home_cleanup_user_cluster_status ON home_cleanups(user_id, server_name, status);
