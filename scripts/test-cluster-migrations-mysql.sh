#!/usr/bin/env bash
# Synthetic fixtures only. No host ports, production credentials, or data mounts.
set -Eeuo pipefail
repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
migrations="$repo/src/main/resources/db/migration"
image=mysql@sha256:a532724022429812ec797c285c1b540a644c15e248579c6bfdf12a8fbaab4964
docker_cmd=(docker --host=unix:///var/run/docker.sock)
container_id=''
cleanup() {
  local rc=$?
  if [[ -n "$container_id" ]]; then
    [[ "$("${docker_cmd[@]}" inspect --format '{{index .Config.Labels "provi.test"}}' "$container_id")" == password-migration ]] || exit 91
    if (( rc != 0 )); then
      "${docker_cmd[@]}" inspect --format 'TEST_CONTAINER_OOM={{.State.OOMKilled}} EXIT={{.State.ExitCode}}' "$container_id"
      "${docker_cmd[@]}" logs --tail 25 "$container_id" 2>&1
    fi
    "${docker_cmd[@]}" rm -fv "$container_id" >/dev/null
    echo TEST_CONTAINER_REMOVED=yes
  fi
  exit "$rc"
}
trap cleanup EXIT
"${docker_cmd[@]}" image inspect "$image" >/dev/null
container_id=$("${docker_cmd[@]}" run -d --name "provi-password-migration-test-$$" \
  --label provi.test=password-migration --network none --memory=1g --cpus=2 \
  --tmpfs /var/lib/mysql:rw,nosuid,size=512m --tmpfs /var/run/mysqld:rw,nosuid,size=16m \
  -e MYSQL_ALLOW_EMPTY_PASSWORD=yes "$image" --skip-log-bin --innodb-redo-log-capacity=64M --innodb-buffer-pool-size=64M)
mysql_exec() { "${docker_cmd[@]}" exec -i "$container_id" mysql -uroot --batch --skip-column-names "$@"; }
ready=no
for ((i=0; i<60; i++)); do
  # The image starts a temporary mysqld during initialization; wait for final PID 1 too.
  if [[ "$("${docker_cmd[@]}" exec "$container_id" cat /proc/1/comm 2>/dev/null)" == mysqld ]] && mysql_exec -e 'SELECT 1' >/dev/null 2>&1; then ready=yes; break; fi
  sleep 1
done
[[ "$ready" == yes ]] || { echo '[FAIL] Isolated MySQL did not become ready'; exit 1; }
[[ "$(mysql_exec -e 'SELECT VERSION()')" == 8.0.36 ]]
mysql_exec -e "SELECT CONCAT('MYSQL_VERSION=',VERSION()); CREATE DATABASE migration_ok; CREATE DATABASE migration_blocked;"
for database in migration_ok migration_blocked; do
  while IFS= read -r migration; do
    version=${migration##*/V}; version=${version%%__*}
    (( version <= 29 )) || continue
    mysql_exec "$database" < "$migration"
  done < <(printf '%s\n' "$migrations"/V*.sql | sort -V)
  mysql_exec "$database" <<'SQL'
INSERT INTO users(user_id,created_at,department,email,is_active,name,password,phone,role,student_id,ubuntu_username,ubuntu_password_hash)
VALUES(101,NOW(),'fixture','fixture101@example.invalid',1,'fixture101','web-old-fixture','00000000000','USER','fixture101','fixture101','$6$old$fixture');
INSERT INTO change_request(change_request_id,created_at,change_type,status,requested_by)
VALUES(201,NOW(),'PASSWORD','FULFILLED',101),(202,NOW(),'PASSWORD','PENDING',101);
INSERT INTO password_reset_requests(password_reset_request_id,created_at,user_id,change_request_id,job_id,password_hash,ubuntu_password_hash)
VALUES(301,NOW(),101,201,901,NULL,NULL),(302,NOW(),101,202,NULL,'new-web-fixture','$6$new$fixture');
INSERT INTO home_cleanups(home_cleanup_id,created_at,status,ubuntu_username,ubuntu_uid,last_container_ended_at,job_id,user_id,size_bytes)
VALUES(401,NOW(),'SUCCESS','fixture101',101,NOW(),902,101,1234),
      (402,NOW(),'FAILED','fixture101',101,NOW(),903,101,5678);
SQL
done
snapshot() {
  mysql_exec migration_ok -e '
SELECT * FROM users ORDER BY user_id;
SELECT * FROM change_request ORDER BY change_request_id;
SELECT password_reset_request_id,created_at,updated_at,password_hash,ubuntu_password_hash,job_id,user_id,change_request_id FROM password_reset_requests ORDER BY 1;
SELECT home_cleanup_id,created_at,updated_at,status,ubuntu_username,ubuntu_uid,last_container_ended_at,job_id,failure_code,user_id,size_bytes FROM home_cleanups ORDER BY 1;' | sha256sum | cut -d ' ' -f1
}
before=$(snapshot)
mysql_exec migration_ok < "$migrations/V30__home_cleanup_cluster.sql"
mysql_exec migration_ok < "$migrations/V31__password_reset_targets.sql"
[[ "$(snapshot)" == "$before" ]]
[[ "$(mysql_exec migration_ok -e 'SELECT COUNT(*) FROM password_reset_targets')" == 0 ]]
[[ "$(mysql_exec migration_ok -e "SELECT COUNT(*) FROM home_cleanups WHERE server_name='FARM'")" == 2 ]]
[[ "$(mysql_exec migration_ok -e "SELECT COUNT(*) FROM password_reset_requests WHERE execution_phase='READY' AND rollback_hash IS NULL")" == 2 ]]
echo EXISTING_ROWS_AND_PASSWORD_VALUES=preserved
echo HISTORICAL_PASSWORD_TARGET_BACKFILL=none
echo HISTORICAL_HOME_ROWS=FARM
mysql_exec migration_ok <<'SQL'
INSERT INTO password_reset_targets(password_reset_request_id,server_name,username,state,operation_id,rollback_state,rollback_operation_id)
VALUES(302,'FARM','fixture101','SUCCESS',10001,'SUCCESS',10003),
      (302,'LAB','fixture101','FAILED',10002,'RECOVERY_REQUIRED',10004);
START TRANSACTION;
UPDATE users SET password='must-not-persist' WHERE user_id=101;
UPDATE change_request SET status='FULFILLED' WHERE change_request_id=202;
ROLLBACK;
SQL
[[ "$(snapshot)" == "$before" ]]
[[ "$(mysql_exec migration_ok -e 'SELECT COUNT(*) FROM password_reset_targets WHERE password_reset_request_id=302')" == 2 ]]
if mysql_exec migration_ok -e "INSERT INTO password_reset_targets(password_reset_request_id,server_name,username,state) VALUES(302,'LAB','fixture101','READY')" >/dev/null 2>&1; then
  echo '[FAIL] Duplicate cluster target accepted'; exit 1
fi
echo TARGET_CLUSTER_KEY_AND_DB_ROLLBACK=passed
mysql_exec migration_blocked -e "UPDATE change_request SET status='PROCESSING' WHERE change_request_id=202"
if failure=$(mysql_exec migration_blocked < "$migrations/V31__password_reset_targets.sql" 2>&1); then
  echo '[FAIL] In-flight legacy request did not block migration'; exit 1
fi
[[ "$failure" == *'3819'* ]] || { printf '%s\n' "$failure"; exit 1; }
[[ "$(mysql_exec migration_blocked -e "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='migration_blocked' AND table_name='password_reset_requests' AND column_name IN ('execution_phase','rollback_hash')")" == 0 ]]
[[ "$(mysql_exec migration_blocked -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='migration_blocked' AND table_name='password_reset_targets'")" == 0 ]]
echo INFLIGHT_REQUEST_GUARD=blocked-before-persistent-DDL
echo MYSQL_MIGRATION_REHEARSAL=passed
