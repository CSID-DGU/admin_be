package DGU_AI_LAB.admin_be.domain.requests.repository;

import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.containerImage.repository.ContainerImageRepository;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.resourceGroups.repository.ResourceGroupRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class RequestRepositoryTest {

    @Autowired
    private RequestRepository requestRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ResourceGroupRepository resourceGroupRepository;

    @Autowired
    private ContainerImageRepository containerImageRepository;

    private User user;
    private ResourceGroup resourceGroup;
    private ContainerImage containerImage;
    private Request pendingRequest;
    private Request fulfilledRequest;

    @BeforeEach
    void setUp() {
        user = userRepository.save(User.builder()
                .email("test@dgu.ac.kr")
                .password("encoded")
                .name("홍길동")
                .studentId("2021001234")
                .phone("010-1111-2222")
                .department("컴퓨터공학과")
                .ubuntuUsername("pendinguser")
                .build());
        user.ubuntuAccountFor("FARM");

        resourceGroup = resourceGroupRepository.save(ResourceGroup.builder()
                .resourceGroupName("GPU Server A")
                .description("메인 GPU 서버")
                .serverName("FARM")
                .build());

        containerImage = containerImageRepository.save(ContainerImage.builder()
                .imageName("pytorch")
                .imageVersion("2.1.0")
                .cudaVersion("11.8")
                .description("PyTorch 2.1.0")
                .build());

        pendingRequest = requestRepository.save(Request.builder()
                .expiresAt(LocalDateTime.now().plusDays(30))
                .usagePurpose("연구 목적")
                .formAnswers("{}")
                .user(user)
                .resourceGroup(resourceGroup)
                .containerImage(containerImage)
                .build());

        User fulfilledOwner = userRepository.save(User.builder()
                .email("fulfilled@dgu.ac.kr")
                .password("encoded")
                .name("김철수")
                .studentId("2021005678")
                .phone("010-3333-4444")
                .department("컴퓨터공학과")
                .ubuntuUsername("fulfilleduser")
                .build());
        fulfilledOwner.ubuntuAccountFor("FARM");

        Request req2 = Request.builder()
                .expiresAt(LocalDateTime.now().plusDays(60))
                .usagePurpose("머신러닝")
                .formAnswers("{}")
                .user(fulfilledOwner)
                .resourceGroup(resourceGroup)
                .containerImage(containerImage)
                .build();
        req2.markAsProcessing();
        req2.prepareAsyncApproval(containerImage, resourceGroup, null);
        req2.completeApproval();
        fulfilledRequest = requestRepository.save(req2);

        // 같은 사용자(같은 유저네임)의 종료된 이력.
        Request denied = Request.builder()
                .expiresAt(LocalDateTime.now().plusDays(10))
                .usagePurpose("지난 신청")
                .formAnswers("{}")
                .user(user)
                .resourceGroup(resourceGroup)
                .containerImage(containerImage)
                .build();
        denied.reject("리소스 부족");
        requestRepository.save(denied);
    }

    @Test
    void testPodListIncludesDeniedOnlyDuringItsTestLifetime() {
        LocalDateTime now = LocalDateTime.now();
        Request current = testFailure(now.plusHours(3));
        testFailure(now.minusSeconds(1));
        List<Request> results = requestRepository.findVisibleTestRequests(
                List.of(Status.PENDING, Status.PROCESSING), Status.DENIED, now);

        assertThat(results).extracting(Request::getRequestId).containsExactly(current.getRequestId());
    }

    private Request testFailure(LocalDateTime expiresAt) {
        Request test = Request.builder().user(user).resourceGroup(resourceGroup).containerImage(containerImage)
                .formAnswers("{}").usagePurpose("테스트").expiresAt(expiresAt).build();
        test.markAsTest("FARM7");
        test.reject("신청 설정 조회 실패");
        return requestRepository.saveAndFlush(test);
    }

    @Nested
    @DisplayName("findAllByUser")
    class FindAllByUser {

        @Test
        @DisplayName("특정 유저의 모든 요청을 조회한다")
        void findAllByUser_returnsUserRequests() {
            List<Request> result = requestRepository.findAllByUser_UserId(user.getUserId());

            assertThat(result).hasSize(2);
        }
    }

    @Nested
    @DisplayName("findByUbuntuAccountUsernameAndStatusInOrderByRequestIdDesc")
    class FindByUbuntuUsernameAndStatusIn {

        @Test
        @DisplayName("살아있는 상태의 Request만 반환한다")
        void returnsOpenRequest_whenExists() {
            List<Request> result = requestRepository
                    .findByUbuntuAccountUsernameAndStatusInOrderByRequestIdDesc("pendinguser", Status.openStatuses());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getStatus()).isEqualTo(Status.PENDING);
        }

        @Test
        @DisplayName("존재하지 않는 ubuntuUsername으로 조회하면 빈 목록을 반환한다")
        void returnsEmpty_whenNotExists() {
            List<Request> result = requestRepository
                    .findByUbuntuAccountUsernameAndStatusInOrderByRequestIdDesc("notexist", Status.openStatuses());

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("같은 유저네임의 종료된(DENIED) 이력은 제외한다 — 유저네임은 더 이상 유일하지 않다")
        void excludesClosedHistory() {
            List<Request> all = requestRepository.findAllByUser_UserId(user.getUserId());
            assertThat(all).filteredOn(r -> "pendinguser".equals(r.getUbuntuUsername())).hasSize(2);

            List<Request> result = requestRepository
                    .findByUbuntuAccountUsernameAndStatusInOrderByRequestIdDesc("pendinguser", Status.openStatuses());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getStatus()).isEqualTo(Status.PENDING);
        }

        @Test
        @DisplayName("FARM과 LAB 유저네임이 다르면 계정의 서버와 신청 서버가 모두 맞는 행만 반환한다")
        void scopesDifferentServerUsernamesToMatchingAccountAndRequest() {
            ResourceGroup lab = resourceGroupRepository.save(ResourceGroup.builder()
                    .resourceGroupName("LAB GPU")
                    .description("LAB")
                    .serverName("LAB")
                    .build());
            var labAccount = user.ubuntuAccountFor("LAB");
            ReflectionTestUtils.setField(labAccount, "username", "pendinguser-lab");
            Request labRequest = requestRepository.saveAndFlush(Request.builder()
                    .expiresAt(LocalDateTime.now().plusDays(30))
                    .usagePurpose("LAB 연구")
                    .formAnswers("{}")
                    .user(user)
                    .resourceGroup(lab)
                    .containerImage(containerImage)
                    .build());

            assertThat(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                    "pendinguser-lab", "LAB", Status.openStatuses()))
                    .extracting(Request::getRequestId).containsExactly(labRequest.getRequestId());
            assertThat(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                    "pendinguser", "LAB", Status.openStatuses())).isEmpty();
            assertThat(requestRepository.findByUbuntuAccountUsernameAndStatusInOrderByRequestIdDesc(
                    "pendinguser-lab", Status.openStatuses()))
                    .extracting(Request::getRequestId).containsExactly(labRequest.getRequestId());
            assertThat(requestRepository.existsByUbuntuAccountUsernameAndClusterIdAndStatusIn(
                    "pendinguser-lab", "LAB", List.of(Status.PENDING))).isTrue();
            assertThat(requestRepository.existsByUbuntuAccountUsernameAndClusterIdAndStatusIn(
                    "pendinguser", "LAB", List.of(Status.PENDING))).isFalse();
        }
    }

    @Nested
    @DisplayName("findAllByStatus")
    class FindAllByStatus {

        @Test
        @DisplayName("PENDING 상태 요청 목록을 조회한다")
        void findAllByStatus_returnsPendingRequests() {
            List<Request> result = requestRepository.findAllByStatus(Status.PENDING);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getUbuntuUsername()).isEqualTo("pendinguser");
        }

        @Test
        @DisplayName("FULFILLED 상태 요청 목록을 조회한다")
        void findAllByStatus_returnsFulfilledRequests() {
            List<Request> result = requestRepository.findAllByStatus(Status.FULFILLED);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getUbuntuUsername()).isEqualTo("fulfilleduser");
        }
    }

    @Nested
    @DisplayName("findAllForAdminList")
    class FindAllForAdminList {

        private final LocalDateTime earliest = LocalDateTime.of(1970, 1, 1, 0, 0);

        @Test
        @DisplayName("고른 상태의 신청을 최신순으로 사용자·서버·이미지와 함께 읽는다")
        void loadsChosenStatusesNewestFirstWithAssociations() {
            List<Request> result = requestRepository.findAllForAdminList(java.util.EnumSet.allOf(Status.class), earliest);

            assertThat(result).hasSize((int) requestRepository.count());
            assertThat(result).extracting(Request::getRequestId).isSortedAccordingTo(java.util.Comparator.reverseOrder());
            Request first = result.get(0);
            assertThat(org.hibernate.Hibernate.isInitialized(first.getUser())).isTrue();
            assertThat(org.hibernate.Hibernate.isInitialized(first.getResourceGroup())).isTrue();
            assertThat(org.hibernate.Hibernate.isInitialized(first.getContainerImage())).isTrue();
        }

        @Test
        @DisplayName("다른 상태의 신청은 빠진다")
        void excludesOtherStatuses() {
            List<Request> result = requestRepository.findAllForAdminList(List.of(Status.FULFILLED), earliest);

            assertThat(result).extracting(Request::getRequestId).containsExactly(fulfilledRequest.getRequestId());
        }

        @Test
        @DisplayName("시작 시각보다 먼저 만들어진 신청은 빠진다")
        void excludesRequestsCreatedBeforeFrom() {
            List<Request> result = requestRepository.findAllForAdminList(
                    java.util.EnumSet.allOf(Status.class), LocalDateTime.now().plusDays(1));

            assertThat(result).isEmpty();
        }
    }

    @Nested
    @DisplayName("countByStatusCreatedFrom")
    class CountByStatusCreatedFrom {

        @Test
        @DisplayName("상태별 건수를 센다")
        void countsPerStatus() {
            List<RequestRepository.StatusCount> rows =
                    requestRepository.countByStatusCreatedFrom(LocalDateTime.of(1970, 1, 1, 0, 0));

            java.util.Map<Status, Long> counts = rows.stream().collect(java.util.stream.Collectors.toMap(
                    RequestRepository.StatusCount::getStatus, RequestRepository.StatusCount::getCount));
            assertThat(counts).containsEntry(Status.PENDING, 1L).containsEntry(Status.FULFILLED, 1L);
            assertThat(counts.values().stream().mapToLong(Long::longValue).sum()).isEqualTo(requestRepository.count());
        }

        @Test
        @DisplayName("시작 시각 뒤에 만들어진 신청이 없으면 비어 있다")
        void emptyWhenNothingAfterFrom() {
            assertThat(requestRepository.countByStatusCreatedFrom(LocalDateTime.now().plusDays(1))).isEmpty();
        }
    }

    @Nested
    @DisplayName("findAllByUser_UserId")
    class FindAllByUserUserId {

        @Test
        @DisplayName("userId로 해당 유저의 모든 요청을 조회한다")
        void findAllByUserUserId_returnsRequests() {
            List<Request> result = requestRepository.findAllByUser_UserId(user.getUserId());

            assertThat(result).hasSize(2);
        }
    }

    @Nested
    @DisplayName("findAllWithUserByExpiredDateBefore (JPQL 파라미터 바인딩)")
    class FindAllWithUserByExpiredDateBefore {

        @Test
        @DisplayName("만료된 FULFILLED 요청이 반환된다")
        void findAllWithUserByExpiredDateBefore_returnsFulfilledExpired() {
            fulfilledRequest.updateExpiresAt(LocalDateTime.now().minusDays(1));
            requestRepository.save(fulfilledRequest);

            List<Request> result = requestRepository.findAllWithUserByExpiredDateBefore(
                    LocalDateTime.now(), Status.FULFILLED
            );

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getStatus()).isEqualTo(Status.FULFILLED);
        }

        @Test
        @DisplayName("PENDING 상태 요청은 만료 대상에 포함되지 않는다")
        void findAllWithUserByExpiredDateBefore_excludesPendingRequests() {
            pendingRequest.updateExpiresAt(LocalDateTime.now().minusDays(1));
            requestRepository.save(pendingRequest);

            List<Request> result = requestRepository.findAllWithUserByExpiredDateBefore(
                    LocalDateTime.now(), Status.FULFILLED
            );

            assertThat(result).noneMatch(r -> r.getStatus() == Status.PENDING);
        }

        @Test
        @DisplayName("미래 만료 FULFILLED 요청은 반환되지 않는다")
        void findAllWithUserByExpiredDateBefore_excludesFutureExpiry() {
            List<Request> result = requestRepository.findAllWithUserByExpiredDateBefore(
                    LocalDateTime.now(), Status.FULFILLED
            );

            assertThat(result).isEmpty();
        }
    }
}
