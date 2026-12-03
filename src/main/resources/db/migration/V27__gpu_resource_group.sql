-- GPU 한 장 단위로 리소스 그룹을 정할 수 있게 한다. 한 노드에 종류가 다른 GPU가 섞여 있으면(LAB5: RTX A6000과
-- RTX PRO 5000) 종류마다 다른 리소스 그룹으로 신청받아야 한다. 비어 있으면 지금처럼 노드의 그룹을 따르므로
-- 기존 행은 그대로 두어도 동작이 바뀌지 않는다.
ALTER TABLE `gpus`
  ADD COLUMN `rsgroup_id` int NULL,
  ADD KEY `idx_gpus_rsgroup` (`rsgroup_id`),
  ADD CONSTRAINT `fk_gpus_rsgroup` FOREIGN KEY (`rsgroup_id`) REFERENCES `resource_groups` (`rsgroup_id`);
