-- FARM과 LAB은 서로 다른 AD/계정 원장을 쓴다. 같은 이름의 공유 그룹도 클러스터마다 별도의 GID를 가진다.
ALTER TABLE `groups`
  ADD COLUMN `server_name` varchar(16) NOT NULL DEFAULT 'FARM' AFTER `group_id`,
  DROP INDEX `UKbp3wo757irwcvou1crjw2i5j5`,
  DROP INDEX `UK5e1idlrilrfmh6ids7omvjedf`,
  ADD CONSTRAINT `uk_groups_server_name` UNIQUE (`server_name`, `group_name`),
  ADD CONSTRAINT `uk_groups_server_gid` UNIQUE (`server_name`, `ubuntu_gid`);

ALTER TABLE `group_operations`
  ADD COLUMN `server_name` varchar(16) NOT NULL DEFAULT 'FARM' AFTER `status`,
  ADD KEY `idx_group_operations_server_status` (`server_name`, `status`);
