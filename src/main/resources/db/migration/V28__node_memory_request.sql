-- 노드별 Pod 메모리 request(보장량, GB). 노드가 메모리 부족에 몰리면 kubelet 은 request 를 많이 넘긴 Pod 부터
-- 내보내므로, 노드 크기에 맞춘 보장량을 준다. 비어 있으면 config-server 기본값(1Gi)을 쓰므로 기존 행은 그대로 둔다.
ALTER TABLE `nodes`
  ADD COLUMN `memory_request_gb` int NULL;
