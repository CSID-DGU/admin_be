-- Config 등록 응답을 잃은 뒤에도 최초 승인 UID/GID·그룹을 대조할 수 있게 한다.
ALTER TABLE requests ADD COLUMN pending_approval_identity JSON NULL;
