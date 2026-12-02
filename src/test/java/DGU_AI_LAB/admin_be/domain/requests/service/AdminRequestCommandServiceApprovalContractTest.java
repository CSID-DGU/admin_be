package DGU_AI_LAB.admin_be.domain.requests.service;

import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApprovalRequestDTO.ExistingHome;
import DGU_AI_LAB.admin_be.domain.warnings.service.SuspensionGuard;
import DGU_AI_LAB.admin_be.global.alert.InMemoryAlertDeduplicator;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.alarm.service.RequestChannelNotifier;
import DGU_AI_LAB.admin_be.domain.alarm.service.UserGuideMailer;
import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.containerImage.repository.ContainerImageRepository;
import DGU_AI_LAB.admin_be.domain.groups.repository.GroupRepository;
import DGU_AI_LAB.admin_be.domain.groups.service.PendingGroupService;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestGroupRepository;
import DGU_AI_LAB.admin_be.domain.groups.service.GroupService;
import DGU_AI_LAB.admin_be.domain.pod.repository.PodExternalPortRepository;
import DGU_AI_LAB.admin_be.domain.portRequests.service.PortRequestService;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApproveRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ProvisionRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.ProvisionApprovalIdentity;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.ChangeRequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.resourceGroups.repository.ResourceGroupRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.PasswordResetRequestRepository;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.LinkedHashSet;
import java.util.List;
import static org.mockito.ArgumentMatchers.anyLong;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 승인 경로(approveRequest)가 밖에서 관찰되는 호출과 상태 전이를 어떤 순서로 하는지 고정한다.
 * VASC 실험은 admin_be 의 요청 상태를 Operational Baseline 의 시스템 선언으로 읽으므로,
 * 선언 시점과 작업 시작 시점의 앞뒤가 뒤집히면 측정값이 조용히 달라진다.
 *
 * <p>동작(인자·반환값) 검증은 {@code AdminRequestCommandServiceTest} 가 맡는다. 여기서는
 * 순서만 본다. 트랜잭션 템플릿을 몇 번 쓰는지 같은 내부 구현은 고정하지 않는다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("approveRequest 호출 순서 계약")
class AdminRequestCommandServiceApprovalContractTest {

    @Mock private AlarmService alarmService;
    @Mock private RequestChannelNotifier requestChannelNotifier;
    @Mock private UserGuideMailer userGuideMailer;
    @Mock private RequestRepository requestRepository;
    @Mock private UserRepository userRepository;
    @Mock private PasswordResetRequestRepository passwordResetRequestRepository;
    @Mock private ContainerImageRepository containerImageRepository;
    @Mock private ResourceGroupRepository resourceGroupRepository;
    @Mock private ChangeRequestRepository changeRequestRepository;
    @Mock private GroupRepository groupRepository;
    @Mock private RequestGroupRepository requestGroupRepository;
    @Mock private GroupService groupService;
    @Mock private PodExternalPortRepository podExternalPortRepository;
    @Mock private JobClient jobClient;
    @Mock private PortRequestService portRequestService;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private TransactionStatus transactionStatus;

    @Mock private ContainerImage mockImage;
    @Mock private ResourceGroup mockRg;
    @Mock private User mockUser;

    @Mock private SuspensionGuard suspensionGuard;

    private AdminRequestCommandService service;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);

        service = new AdminRequestCommandService(
                alarmService, requestChannelNotifier, userGuideMailer, requestRepository, userRepository, suspensionGuard, passwordResetRequestRepository,
                containerImageRepository,
                resourceGroupRepository, podExternalPortRepository, jobClient,
                new PendingGroupService(groupRepository, requestGroupRepository, mock(EntityManager.class)),
                transactionManager, new InMemoryAlertDeduplicator()
        );

        when(mockUser.getUserId()).thenReturn(100L);
        when(mockUser.getName()).thenReturn("테스트유저");
        when(mockUser.hasUbuntuAccount(any())).thenReturn(false);
        when(userRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(mockUser));
        when(containerImageRepository.findById(1L)).thenReturn(Optional.of(mockImage));
        when(resourceGroupRepository.findById(1)).thenReturn(Optional.of(mockRg));
        when(mockRg.getServerName()).thenReturn("FARM");
    }

    /**
     * 승인 대상 신청의 mock 을 만든다. 상태는 순서대로 PENDING 과 PROCESSING 을 돌려준다.
     * 승인 시작 지점에서 PENDING 을 확인하고, 보상 경로가 다시 물어볼 때 PROCESSING 을 보기 때문이다.
     */
    private Request approvableRequest(Long requestId) {
        Request request = mock(Request.class);
        var intent = new java.util.concurrent.atomic.AtomicReference<ProvisionApprovalIdentity>();
        var generation = new java.util.concurrent.atomic.AtomicReference<Long>();
        org.mockito.Mockito.lenient().when(request.getJobId()).thenReturn(null);
        org.mockito.Mockito.lenient().when(request.getPendingApprovalIdentity()).thenAnswer(call -> intent.get());
        org.mockito.Mockito.lenient().when(request.getApprovalRetryAfterJobId()).thenAnswer(call -> generation.get());
        org.mockito.Mockito.lenient().doAnswer(call -> {
            intent.set(call.getArgument(0));
            generation.set(call.getArgument(1));
            return null;
        }).when(request).expectApproval(any(), any());
        when(request.getRequestId()).thenReturn(requestId);
        when(request.getStatus()).thenReturn(Status.PENDING, Status.PROCESSING);
        when(request.getUbuntuUsername()).thenReturn("testuser");
        when(request.getServerName()).thenReturn("FARM");
        when(mockUser.getUbuntuPasswordHash()).thenReturn("$6$salt$hash");
        when(request.getRequestGroups()).thenReturn(new LinkedHashSet<>());
        when(request.getUser()).thenReturn(mockUser);
        when(request.getResourceGroup()).thenReturn(mockRg);
        when(request.getContainerImage()).thenReturn(mockImage);
        when(requestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
        return request;
    }

    @Test
    @DisplayName("계정을 새로 만드는 승인은 신청을 잠그고 PROCESSING 으로 바꾼 뒤에 작업을 등록한다")
    void newAccountApprovalLocksAndMarksProcessingBeforeRegistering() {
        Long requestId = 301L;
        Request request = approvableRequest(requestId);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, "승인합니다"));

        InOrder order = inOrder(requestRepository, request, jobClient);
        order.verify(requestRepository).findByIdForUpdate(requestId);
        order.verify(request).markAsProcessing();
        order.verify(request).prepareAsyncApproval(mockImage, mockRg, "승인합니다");
        order.verify(jobClient).registerProvision(any(String.class), any(ProvisionRegisterRequestDTO.class));

    }

    @Test
    @DisplayName("관리자가 지도교수 승인을 확인하고 승인하면 그 관리자가 신청에 기록된다")
    void recordsProfessorApprovalAdmin() {
        Long requestId = 310L;
        Request request = approvableRequest(requestId);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, null, 9L));

        verify(request).confirmProfessorApproval(9L);
    }

    @Test
    @DisplayName("승인자 없이 승인하는 경로(테스트 Pod 자동 승인)는 지도교수 승인을 기록하지 않는다")
    void doesNotRecordProfessorApprovalWithoutAdmin() {
        Long requestId = 311L;
        Request request = approvableRequest(requestId);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, null));

        verify(request, never()).confirmProfessorApproval(any());
    }

    @Test
    @DisplayName("계정이 회수된 사람은 영구히 귀속된 자기 UID를 expected_uid로 보내 같은 번호·같은 홈으로 되살린다")
    void sendsOwnUidWhenAccountReleased() {
        Long requestId = 304L;
        approvableRequest(requestId);
        when(mockUser.hasUbuntuAccount(any())).thenReturn(false);
        when(mockUser.ubuntuUidOn(any())).thenReturn(55000L);
        when(mockUser.ubuntuGidOn(any())).thenReturn(55000L);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, null));

        ArgumentCaptor<ProvisionRegisterRequestDTO> captor = ArgumentCaptor.forClass(ProvisionRegisterRequestDTO.class);
        verify(jobClient).registerProvision(any(String.class), captor.capture());
        assertThat(captor.getValue().account().expectedUid()).isEqualTo(55000L);
    }

    @Test
    @DisplayName("등록한 작업 번호를 신청에 남겨, 결과 폴러가 이전 작업의 결과를 반영하지 않게 한다")
    void recordsRegisteredJobId() {
        Long requestId = 303L;
        Request request = approvableRequest(requestId);
        when(jobClient.registerProvision(any(String.class), any(ProvisionRegisterRequestDTO.class))).thenReturn(3616L);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, null));

        InOrder order = inOrder(jobClient, request);
        order.verify(jobClient).registerProvision(any(String.class), any(ProvisionRegisterRequestDTO.class));
        order.verify(request).recordJob(3616L);
    }

    @Test
    @DisplayName("계정을 재사용하는 승인은 그룹 정보를 작업 등록 DTO에 실어 보내고 로컬로는 그룹을 넣지 않는다")
    void reusedAccountApprovalSendsGroupsWithRegistration() {
        Long requestId = 302L;
        Request request = approvableRequest(requestId);
        when(mockUser.hasUbuntuAccount(any())).thenReturn(true);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, null));

        ArgumentCaptor<ProvisionRegisterRequestDTO> captor = ArgumentCaptor.forClass(ProvisionRegisterRequestDTO.class);
        InOrder order = inOrder(request, jobClient);
        order.verify(request).prepareAsyncApproval(mockImage, mockRg, null);
        order.verify(jobClient).registerProvision(any(String.class), captor.capture());
        assertThat(captor.getValue().account()).isNull();

    }

    private ApproveRequestDTO recoveredApprovalRequest(long id) {
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(null);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(null);
        return new ApproveRequestDTO(id, 1L, 1, null, 9L, new ExistingHome(10104L, 10103L, "testgroup"));
    }

    @Test
    void completedStrictJobIsCorrelatedAndLeftForTheNormalPoller() {
        long id = 489L;
        Request request = approvableRequest(id);
        var dto = recoveredApprovalRequest(id);
        var expected = new java.util.concurrent.atomic.AtomicReference<ProvisionApprovalIdentity>();
        when(jobClient.registerProvision(anyString(), any())).thenAnswer(call -> {
            expected.set(call.<ProvisionRegisterRequestDTO>getArgument(1).approvalIdentity());
            throw new BusinessException(ErrorCode.POD_CREATION_FAILED);
        });
        when(jobClient.getResult("FARM", "provision", id)).thenAnswer(call -> new JobResultResponseDTO(
                String.valueOf(id), "provision", 83L, "SUCCESS", null, null,
                new JobResultResponseDTO.Result(10104L, 10103L, "pod", "node", List.of()), "testuser", expected.get(), null, null));

        service.approveRequest(dto);

        verify(request).expectApproval(expected.get(), null);
        verify(request).recordJob(83L);
        verify(request, never()).revertToPending();
    }

    @Test
    void priorSuccessWithoutMatchingUidGidDoesNotAdoptOrReopenTheRequest() {
        long id = 490L;
        Request request = approvableRequest(id);
        var dto = recoveredApprovalRequest(id);
        doThrow(new BusinessException(ErrorCode.POD_CREATION_FAILED)).when(jobClient).registerProvision(anyString(), any());
        when(jobClient.getResult("FARM", "provision", id)).thenReturn(new JobResultResponseDTO(
                String.valueOf(id), "provision", 22L, "SUCCESS", null, null, null, "testuser", null, null, null));

        assertThatThrownBy(() -> service.approveRequest(dto)).isInstanceOf(BusinessException.class);
        verify(request, never()).revertToPending();
        verify(request, never()).recordJob(anyLong());
    }

    @Test
    void administratorReapprovalAfterSafeFailurePassesPriorJobWithoutExtraInput() {
        long id = 492L;
        Request request = approvableRequest(id);
        when(request.getApproval()).thenReturn(new Request.ProvisionApproval(null, null, 65L));
        when(jobClient.registerProvision(anyString(), any())).thenReturn(88L);
        service.approveRequest(recoveredApprovalRequest(id));

        var wire = ArgumentCaptor.forClass(ProvisionRegisterRequestDTO.class);
        verify(jobClient).registerProvision(eq("FARM"), wire.capture());
        assertThat(wire.getValue().retryAfterJobId()).isEqualTo(65L);
        verify(request).expectApproval(wire.getValue().approvalIdentity(), 65L);
        verify(request).recordJob(88L);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void delayedResponseFromFirstApprovalNeverChangesANewerGeneration(boolean rejected) {
        long id = 493L;
        Request request = approvableRequest(id);
        var dto = recoveredApprovalRequest(id);
        when(jobClient.registerProvision(anyString(), any())).thenAnswer(call -> {
            var original = call.<ProvisionRegisterRequestDTO>getArgument(1);
            request.expectApproval(original.approvalIdentity(), 90L);
            if (rejected) throw new BusinessException(ErrorCode.APPROVAL_IDENTITY_CONFLICT);
            return 45L;
        });
        if (rejected) {
            assertThatThrownBy(() -> service.approveRequest(dto)).isInstanceOf(BusinessException.class);
        } else {
            service.approveRequest(dto);
        }
        verify(request, never()).recordJob(45L);
        verify(request, never()).revertToPending();
    }

    @Test
    void explicitDifferentApprovalNeverLooksUpAnOlderSuccessfulResult() {
        long id = 491L;
        Request request = approvableRequest(id);
        var dto = recoveredApprovalRequest(id);
        doThrow(new BusinessException(ErrorCode.APPROVAL_IDENTITY_CONFLICT)).when(jobClient).registerProvision(anyString(), any());

        assertThatThrownBy(() -> service.approveRequest(dto)).isInstanceOf(BusinessException.class);
        verify(jobClient, never()).getResult(anyString(), anyString(), anyLong());
        verify(request).revertToPending();
        verify(request, never()).recordJob(anyLong());
    }

    @Test
    void verifiedExistingHomeRequiresItsOwnerAndDistinctPrimaryGroup() {
        when(jobClient.registerProvision(anyString(), any())).thenReturn(23L);
        approvableRequest(401L);
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(null);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(null);
        var identity = new ExistingHome(20006L, 20005L, "labmiggroup");

        service.approveRequest(new ApproveRequestDTO(401L, 1L, 1, null, 9L, identity));

        var body = ArgumentCaptor.forClass(ProvisionRegisterRequestDTO.class);
        verify(jobClient).registerProvision(eq("FARM"), body.capture());
        assertThat(body.getValue().homeMustExist()).isTrue();
        assertThat(body.getValue().accountMustExist()).isNull();
        assertThat(body.getValue().account().expectedUid()).isEqualTo(20006L);
        assertThat(body.getValue().account().expectedGid()).isEqualTo(20005L);
        assertThat(body.getValue().account().primaryGroupName()).isEqualTo("labmiggroup");
    }

    @Test
    void verifiedActiveAccountIsNeverRecreated() {
        when(jobClient.registerProvision(anyString(), any())).thenReturn(23L);
        approvableRequest(402L);
        when(mockUser.hasUbuntuAccount("FARM")).thenReturn(true);
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(20006L);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(20005L);

        service.approveRequest(new ApproveRequestDTO(402L, 1L, 1, null, 9L,
                new ExistingHome(20006L, 20005L, "labmiggroup")));

        var body = ArgumentCaptor.forClass(ProvisionRegisterRequestDTO.class);
        verify(jobClient).registerProvision(eq("FARM"), body.capture());
        assertThat(body.getValue().accountMustExist()).isTrue();
        assertThat(body.getValue().account().expectedGid()).isEqualTo(20005L);
    }

    @Test
    void rejectsExistingHomeWhenRecordedGroupDiffersBeforeContactingConfigServer() {
        approvableRequest(403L);
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(20006L);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(20009L);

        assertThatThrownBy(() -> service.approveRequest(new ApproveRequestDTO(403L, 1L, 1, null, 9L,
                new ExistingHome(20006L, 20005L, "labmiggroup")))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(jobClient);
    }

    @Test
    void rejectsExistingHomeUidOwnedByAnotherProviUser() {
        approvableRequest(404L);
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(null);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(null);
        when(userRepository.isUbuntuUidAssignedToOther("FARM", 20006L, 100L)).thenReturn(true);

        assertThatThrownBy(() -> service.approveRequest(new ApproveRequestDTO(404L, 1L, 1, null, 9L,
                new ExistingHome(20006L, 20005L, "labmiggroup")))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(jobClient);
    }

    @Test
    void reapprovalNeverGuessesThePrimaryGroupOfAReleasedMigratedAccount() {
        approvableRequest(406L);
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(20006L);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(20005L);
        assertThatThrownBy(() -> service.approveRequest(new ApproveRequestDTO(406L, 1L, 1, null, 9L)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("기본 그룹");
        verifyNoInteractions(jobClient);
    }

    @Test
    void missingExistingHomeReturnsToPendingWithoutOrdinaryProvisioning() {
        Request request = approvableRequest(405L);
        when(mockUser.ubuntuUidOn("FARM")).thenReturn(null);
        when(mockUser.ubuntuGidOn("FARM")).thenReturn(null);
        doThrow(new BusinessException("HOME_NOT_FOUND", ErrorCode.POD_CREATION_FAILED))
                .when(jobClient).registerProvision(eq("FARM"), any());

        assertThatThrownBy(() -> service.approveRequest(new ApproveRequestDTO(405L, 1L, 1, null, 9L,
                new ExistingHome(20006L, 20005L, "labmiggroup")))).hasMessageContaining("HOME_NOT_FOUND");

        var body = ArgumentCaptor.forClass(ProvisionRegisterRequestDTO.class);
        verify(jobClient).registerProvision(eq("FARM"), body.capture());
        assertThat(body.getValue().homeMustExist()).isTrue();
        verify(request).revertToPending();
        verify(request, never()).completeApproval();
    }

    @Test
    @DisplayName("작업 등록이 실패하면 관리자에게 먼저 알리고 그다음에 신청을 PENDING 으로 되돌리며, 예외는 그대로 전파한다")
    void registrationFailureNotifiesBeforeReverting() {
        Long requestId = 303L;
        Request request = approvableRequest(requestId);
        doThrow(new BusinessException(ErrorCode.POD_CREATION_FAILED))
                .when(jobClient).registerProvision(any(String.class), any());

        assertThatThrownBy(() -> service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, null)))
                .isInstanceOf(BusinessException.class);

        InOrder order = inOrder(jobClient, alarmService, request);
        order.verify(jobClient).registerProvision(any(String.class), any(ProvisionRegisterRequestDTO.class));
        order.verify(alarmService).alertNeedsAction(
                eq("notification.admin.approval.register-failed"), any(Object[].class));
        order.verify(request).revertToPending();
    }

    @Test
    @DisplayName("승인 경로는 완료를 선언하지 않는다")
    void approvalNeverDeclaresCompletion() {
        Long requestId = 304L;
        Request request = approvableRequest(requestId);

        service.approveRequest(new ApproveRequestDTO(requestId, 1L, 1, "승인합니다"));

        // 완료 선언은 작업이 성공한 뒤 completeApprovalJob 에서만 일어난다.
        verify(request, never()).completeApproval();
    }
}
