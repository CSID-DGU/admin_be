package DGU_AI_LAB.admin_be.domain.users.entity;

import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UserTest {

    private User user;

    @BeforeEach
    void setUp() {
        user = User.builder()
                .email("test@dgu.ac.kr")
                .password("encodedPassword")
                .name("홍길동")
                .studentId("2021001234")
                .phone("010-1234-5678")
                .department("컴퓨터공학과")
                .ubuntuUsername("honggildong")
                .build();
    }

    @Nested
    @DisplayName("우분투 계정")
    class UbuntuAccount {

        @Test
        @DisplayName("가입 시 유저네임만 정해지고 UID/GID는 아직 없다 — 승인받지 못할 사용자에게 리눅스 계정을 미리 만들지 않는다")
        void freshUser_hasUsernameButNoAccountYet() {
            assertThat(user.getUbuntuUsername()).isEqualTo("honggildong");
            assertThat(user.hasUbuntuAccount()).isFalse();
        }

        @Test
        @DisplayName("첫 승인에서 받은 UID/GID를 배정하면 계정 보유 상태가 된다")
        void assignUbuntuAccount_marksAccountAsOwned() {
            user.assignUbuntuAccount(20001L, 20001L);

            assertThat(user.hasUbuntuAccount()).isTrue();
            assertThat(user.getUbuntuUid()).isEqualTo(20001L);
            assertThat(user.getUbuntuGid()).isEqualTo(20001L);
        }

        @Test
        @DisplayName("같은 UID/GID를 다시 배정하면 조용히 통과한다 — 동시 승인이 같은 값으로 도달할 수 있다")
        void assignUbuntuAccount_isIdempotentForSameValues() {
            user.assignUbuntuAccount(20001L, 20001L);

            user.assignUbuntuAccount(20001L, 20001L);

            assertThat(user.getUbuntuUid()).isEqualTo(20001L);
        }

        @Test
        @DisplayName("이미 다른 UID가 배정돼 있으면 덮어쓰지 않고 실패한다 — 한 웹 계정이 리눅스 계정 두 개를 가리키면 홈 소유권이 어긋난다")
        void assignUbuntuAccount_rejectsConflictingValues() {
            user.assignUbuntuAccount(20001L, 20001L);

            assertThatThrownBy(() -> user.assignUbuntuAccount(20002L, 20002L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.UBUNTU_ACCOUNT_ALREADY_ASSIGNED);
            assertThat(user.getUbuntuUid()).isEqualTo(20001L);
        }

        @Test
        @DisplayName("UID/GID가 없거나 0 이하이면 배정을 거부한다")
        void assignUbuntuAccount_rejectsInvalidIds() {
            assertThatThrownBy(() -> user.assignUbuntuAccount(null, 20001L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.UID_ALLOCATION_FAILED);
            assertThatThrownBy(() -> user.assignUbuntuAccount(0L, 20001L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.UID_ALLOCATION_FAILED);
        }

        @Test
        @DisplayName("계정을 회수해도 유저네임·UID·GID는 남는다 — 사람을 가리키는 값이라 되살릴 때 같은 번호를 쓴다")
        void releaseUbuntuAccount_keepsIdentity() {
            user.assignUbuntuAccount(20001L, 20001L);

            user.beginUbuntuAccountRelease();
            user.releaseUbuntuAccount();

            assertThat(user.hasUbuntuAccount()).isFalse();
            assertThat(user.getUbuntuUid()).isEqualTo(20001L);
            assertThat(user.getUbuntuGid()).isEqualTo(20001L);
            assertThat(user.getUbuntuUsername()).isEqualTo("honggildong");
        }

        @Test
        @DisplayName("회수된 계정은 같은 UID/GID로만 되살릴 수 있다 — 다른 번호면 보존된 홈의 소유자와 어긋난다")
        void reassignAfterRelease_requiresSameIds() {
            user.assignUbuntuAccount(20001L, 20001L);
            user.beginUbuntuAccountRelease();
            user.releaseUbuntuAccount();

            assertThatThrownBy(() -> user.assignUbuntuAccount(20002L, 20002L))
                    .isInstanceOf(BusinessException.class);

            user.assignUbuntuAccount(20001L, 20001L);
            assertThat(user.hasUbuntuAccount()).isTrue();
        }

        @Test
        @DisplayName("회수 생명주기: NONE은 회수할 것이 없고, ACTIVE → RELEASING → NONE으로만 끝난다")
        void releaseLifecycle() {
            assertThat(user.beginUbuntuAccountRelease()).isFalse();
            assertThat(user.getUbuntuAccountStatus()).isEqualTo(UbuntuAccountStatus.NONE);
            assertThatThrownBy(user::releaseUbuntuAccount).isInstanceOf(BusinessException.class);

            user.assignUbuntuAccount(20001L, 20001L);
            assertThatThrownBy(user::releaseUbuntuAccount).isInstanceOf(BusinessException.class);

            assertThat(user.beginUbuntuAccountRelease()).isTrue();
            assertThat(user.hasUbuntuAccount()).isFalse();
            assertThat(user.isReleasingUbuntuAccount()).isTrue();
            // 관리자의 재시도는 그대로 RELEASING이다.
            assertThat(user.beginUbuntuAccountRelease()).isTrue();

            user.releaseUbuntuAccount();
            assertThat(user.getUbuntuAccountStatus()).isEqualTo(UbuntuAccountStatus.NONE);
        }

        @Test
        @DisplayName("회수 중에는 계정을 배정하지 않는다 — 곧 지워질 계정에 새 컨테이너가 붙는다")
        void assignWhileReleasingIsRejected() {
            user.assignUbuntuAccount(20001L, 20001L);
            user.beginUbuntuAccountRelease();

            assertThatThrownBy(() -> user.assignUbuntuAccount(20001L, 20001L))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.UBUNTU_ACCOUNT_RELEASING);
        }

        @Test
        @DisplayName("회수할 노드를 몰라 보류하면 계정이 살아 있는 상태로 돌아간다")
        void abortRelease() {
            user.assignUbuntuAccount(20001L, 20001L);
            user.beginUbuntuAccountRelease();

            user.abortUbuntuAccountRelease();

            assertThat(user.hasUbuntuAccount()).isTrue();
        }

        @Test
        @DisplayName("계정을 회수하면 해당 서버의 그룹 소속만 비운다 — 다른 AD 원장은 보존한다")
        void releaseUbuntuAccount_clearsGroups() {
            user.assignUbuntuAccount(20001L, 20001L);
            user.assignUbuntuAccount("LAB", 10002L, 10002L);
            Group farm = new Group("FARM", "farm-team", 70001L);
            Group lab = new Group("LAB", "lab-team", 70001L);
            setGroupId(farm, 1L);
            setGroupId(lab, 2L);
            user.addGroupIfAbsent(farm);
            user.addGroupIfAbsent(lab);

            user.beginUbuntuAccountRelease();
            user.releaseUbuntuAccount();

            assertThat(user.getUserGroups()).extracting(userGroup -> userGroup.getGroup().getGroupName())
                    .containsExactly("lab-team");
        }

        @Test
        @DisplayName("서버마다 계정이 따로다 — 다른 서버 계정은 기본 서버 옛 컬럼을 건드리지 않는다")
        void accountsAreSeparatePerServer() {
            user.assignUbuntuAccount("LAB", 10002L, 10002L);

            assertThat(user.hasUbuntuAccount("LAB")).isTrue();
            assertThat(user.hasUbuntuAccount(User.PRIMARY_SERVER)).isFalse();
            assertThat(user.getUbuntuUid()).isNull();
            assertThat(user.ubuntuUidOn("lab")).isEqualTo(10002L);

            user.assignUbuntuAccount(User.PRIMARY_SERVER, 20001L, 20001L);
            assertThat(user.getUbuntuUid()).isEqualTo(20001L);
            assertThat(user.getUbuntuAccountStatus()).isEqualTo(UbuntuAccountStatus.ACTIVE);
            assertThat(user.ubuntuUidOn("LAB")).isEqualTo(10002L);
        }

        @Test
        @DisplayName("기본 서버 계정의 변경은 옛 컬럼에 미러링된다(롤백 안전)")
        void primaryServerWritesAreMirrored() {
            user.assignUbuntuAccount(User.PRIMARY_SERVER, 20001L, 20001L);
            user.beginUbuntuAccountRelease(User.PRIMARY_SERVER);
            assertThat(user.getUbuntuAccountStatus()).isEqualTo(UbuntuAccountStatus.RELEASING);

            user.releaseUbuntuAccount(User.PRIMARY_SERVER);
            assertThat(user.getUbuntuAccountStatus()).isEqualTo(UbuntuAccountStatus.NONE);
            assertThat(user.getUbuntuUid()).isEqualTo(20001L);
        }

        @Test
        @DisplayName("다른 서버 계정을 회수하면 그 서버 소속만 지우고 기본 서버 소속은 남긴다")
        void releasingOtherServerKeepsGroups() {
            user.assignUbuntuAccount(User.PRIMARY_SERVER, 20001L, 20001L);
            user.assignUbuntuAccount("LAB", 10002L, 10002L);
            Group farm = new Group("FARM", "farm-team", 70001L);
            Group lab = new Group("LAB", "lab-team", 70001L);
            setGroupId(farm, 1L);
            setGroupId(lab, 2L);
            user.addGroupIfAbsent(farm);
            user.addGroupIfAbsent(lab);

            user.beginUbuntuAccountRelease("LAB");
            user.releaseUbuntuAccount("LAB");

            assertThat(user.getUserGroups()).extracting(userGroup -> userGroup.getGroup().getGroupName())
                    .containsExactly("farm-team");
            assertThat(user.hasUbuntuAccount(User.PRIMARY_SERVER)).isTrue();
            assertThat(user.isReleasingUbuntuAccount()).isFalse();
        }

        @Test
        @DisplayName("전 서버 회수는 계정 있는 서버만 RELEASING으로 바꾸고 NONE 계정은 건드리지 않는다")
        void beginReleaseOnAllServers_onlyAffectsExistingAccounts() {
            user.assignUbuntuAccount(User.PRIMARY_SERVER, 20001L, 20001L);
            user.assignUbuntuAccount("LAB", 10002L, 10002L);
            user.beginUbuntuAccountRelease("LAB");
            user.releaseUbuntuAccount("LAB");
            user.assignUbuntuAccount("LAB", 10002L, 10002L);

            assertThat(user.beginUbuntuAccountReleaseOnAllServers()).isTrue();
            assertThat(user.isReleasingUbuntuAccount(User.PRIMARY_SERVER)).isTrue();
            assertThat(user.isReleasingUbuntuAccount("LAB")).isTrue();
            assertThat(user.getUbuntuAccountStatus()).isEqualTo(UbuntuAccountStatus.RELEASING);

            user.releaseUbuntuAccount("LAB");
            assertThat(user.isReleasingUbuntuAccount(User.PRIMARY_SERVER)).isTrue();
            assertThat(user.isReleasingUbuntuAccount()).isTrue();
        }

        @Test
        @DisplayName("회수할 계정이 없으면 전 서버 회수는 false다")
        void beginReleaseOnAllServers_noAccounts() {
            assertThat(user.beginUbuntuAccountReleaseOnAllServers()).isFalse();
        }

        @Test
        @DisplayName("계정이 없는 서버의 유저네임은 가입 때 고른 이름이다")
        void usernameFallsBackToChosenName() {
            assertThat(user.ubuntuUsernameOn("LAB")).isEqualTo("honggildong");
            assertThat(user.beginUbuntuAccountRelease("LAB")).isFalse();
            assertThat(user.hasAnyUbuntuAccountInLedger()).isFalse();
        }
    }

    private static void setGroupId(Group group, Long id) {
        try {
            java.lang.reflect.Field field = Group.class.getDeclaredField("groupId");
            field.setAccessible(true);
            field.set(group, id);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Nested
    @DisplayName("Builder 기본값")
    class DefaultValues {

        @Test
        @DisplayName("기본 역할은 USER이다")
        void defaultRole_isUser() {
            assertThat(user.getRole()).isEqualTo(Role.USER);
        }

        @Test
        @DisplayName("기본 활성화 상태는 true이다")
        void defaultIsActive_isTrue() {
            assertThat(user.getIsActive()).isTrue();
        }

        @Test
        @DisplayName("생성 시 lastLoginAt이 설정된다")
        void lastLoginAt_isSetOnCreation() {
            assertThat(user.getLastLoginAt()).isNotNull();
        }
    }

    @Nested
    @DisplayName("updatePassword")
    class UpdatePassword {

        @Test
        @DisplayName("새 비밀번호로 업데이트한다")
        void updatePassword_changesPassword() {
            user.updatePassword("newEncodedPassword");

            assertThat(user.getPassword()).isEqualTo("newEncodedPassword");
        }
    }

    @Nested
    @DisplayName("updatePhone")
    class UpdatePhone {

        @Test
        @DisplayName("새 전화번호로 업데이트한다")
        void updatePhone_changesPhone() {
            user.updatePhone("010-9999-8888");

            assertThat(user.getPhone()).isEqualTo("010-9999-8888");
        }
    }

    @Nested
    @DisplayName("withdraw")
    class Withdraw {

        @Test
        @DisplayName("탈퇴하면 isActive가 false가 되고 deletedAt이 설정된다")
        void withdraw_setsInactiveAndDeletedAt() {
            user.withdraw();

            assertThat(user.getIsActive()).isFalse();
            assertThat(user.getDeletedAt()).isNotNull();
        }
    }

    @Test
    @DisplayName("reactivate: 지난 졸업 예정일이 남아 곧바로 다시 비활성화되지 않도록 졸업 예정일을 비운다")
    void reactivateClearsGraduationDate() {
        user.updateExpectedGraduationDate(java.time.LocalDate.of(2026, 1, 1));
        user.withdraw();

        user.reactivate();

        assertThat(user.getIsActive()).isTrue();
        assertThat(user.getExpectedGraduationDate()).isNull();
    }
}
