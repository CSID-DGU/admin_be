package DGU_AI_LAB.admin_be.domain.users.entity;

/** 사용자 등급. 관리 권한은 ADMIN만 가지며, 권한 검사는 모두 "ADMIN인지"로 한다. */
public enum Role {
    /** 서버 관리자. */
    ADMIN,
    /** 사용자. */
    USER,
    /** LAB 관리자. 지금은 이름만 구분하고 권한은 USER와 같다. */
    LAB_ADMIN
}
