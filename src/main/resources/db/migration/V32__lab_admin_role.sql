-- 사용자 등급에 LAB 관리자(LAB_ADMIN)를 더한다. 권한은 USER와 같고 이름만 구분한다. 기존 행은 그대로 둔다.
ALTER TABLE `users`
  MODIFY COLUMN `role` enum('ADMIN','USER','LAB_ADMIN') NOT NULL;
