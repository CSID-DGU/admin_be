package DGU_AI_LAB.admin_be.domain.requests.service;

import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import DGU_AI_LAB.admin_be.domain.groups.repository.GroupRepository;
import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import DGU_AI_LAB.admin_be.domain.nodes.repository.NodeRepository;
import DGU_AI_LAB.admin_be.domain.portRequests.entity.PortRequests;
import DGU_AI_LAB.admin_be.domain.portRequests.repository.PortRequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.AcceptInfoResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.RequestGroup;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.entity.UserGroup;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.global.validation.ReservedLinuxNames;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConfigRequestServiceTest {

    private static final String FARM = "FARM";

    @Mock private RequestRepository requestRepository;
    @Mock private UserRepository userRepository;
    @Mock private PortRequestRepository portRequestRepository;
    @Mock private NodeRepository nodeRepository;
    @Mock private GroupRepository groupRepository;
    @Mock private ReservedLinuxNames reservedLinuxNames;

    private ConfigRequestService service;

    @BeforeEach
    void setUp() {
        service = new ConfigRequestService(requestRepository, userRepository, portRequestRepository, nodeRepository, groupRepository, reservedLinuxNames);
    }

    /** AcceptInfoResponseDTO.groups는 이제 request.getUser().getUserGroups()를 읽으므로 기본은 그룹 없는 계정. */
    private User mockUserWithGroups(UserGroup... groups) {
        User user = mock(User.class);
        when(user.getUserGroups()).thenReturn(new LinkedHashSet<>(List.of(groups)));
        return user;
    }

    private Request mockRequest(long requestId, String username, ResourceGroup resourceGroup) {
        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageName()).thenReturn("cuda");
        when(image.getImageVersion()).thenReturn("11.8");

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(requestId);
        when(request.getUbuntuUsername()).thenReturn(username);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups(); // when(...).thenReturn() 인자 자리에서 다른 mock을 세팅하면 안 됨(Mockito 스터빙 상태 오염)
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);

        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(portRequestRepository.findByRequestRequestId(requestId)).thenReturn(List.of());
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        return request;
    }

    @Test
    @DisplayName("username 가용성은 신청이 아니라 웹 계정(User) 기준으로 판단한다")
    void isUbuntuUsernameAvailable_checksWebAccountsNotRequests() {
        when(userRepository.existsByUbuntuUsername("taken")).thenReturn(true);
        when(userRepository.existsByUbuntuUsername("free")).thenReturn(false);

        assertThat(service.isUbuntuUsernameAvailable("taken")).isFalse();
        assertThat(service.isUbuntuUsernameAvailable("free")).isTrue();
        // 종료된 신청 이력에 같은 유저네임이 남아 있어도 가용성 판단에 끼어들면 안 된다.
        verifyNoInteractions(requestRepository);
    }

    @Test
    @DisplayName("시스템 예약 이름과 같은 이름의 그룹이 있는 username은 쓸 수 없다고 답한다")
    void isUbuntuUsernameAvailable_rejectsReservedAndGroupNames() {
        when(groupRepository.existsByGroupName("developers")).thenReturn(true);
        when(reservedLinuxNames.contains("docker")).thenReturn(true);

        assertThat(service.isUbuntuUsernameAvailable("docker")).isFalse();
        assertThat(service.isUbuntuUsernameAvailable("developers")).isFalse();
    }

    @Test
    @DisplayName("이 신청의 그룹도 보낸다 — 계정으로 옮겨지기 전(첫 컨테이너 생성 중)에도 Pod가 그룹을 받아야 한다")
    void getAcceptInfo_includesThisRequestsGroupsWithoutDuplicates() {
        // Given: 계정은 이미 ailab(2001)을 갖고, 이번 신청은 ailab과 새 팀(70002)을 요구한다
        String username = "testuser";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        Group ailab = mock(Group.class);
        when(ailab.getUbuntuGid()).thenReturn(2001L);
        when(ailab.getGroupName()).thenReturn("ailab");
        when(ailab.getServerName()).thenReturn(FARM);
        Group team = mock(Group.class);
        when(team.getUbuntuGid()).thenReturn(70002L);
        when(team.getGroupName()).thenReturn("teamshare_e2e");
        when(team.getServerName()).thenReturn(FARM);
        UserGroup owned = mock(UserGroup.class);
        when(owned.getGroup()).thenReturn(ailab);
        RequestGroup askedAilab = mock(RequestGroup.class);
        when(askedAilab.getGroup()).thenReturn(ailab);
        RequestGroup askedTeam = mock(RequestGroup.class);
        when(askedTeam.getGroup()).thenReturn(team);

        ContainerImage image = mock(ContainerImage.class);
        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(1L);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups(owned);
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);
        when(request.getRequestGroups()).thenReturn(new LinkedHashSet<>(List.of(askedAilab, askedTeam)));
        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(portRequestRepository.findByRequestRequestId(1L)).thenReturn(List.of());
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        // When
        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        // Then
        assertThat(result.groups()).extracting(AcceptInfoResponseDTO.GroupDTO::gid)
                .containsExactly(2001L, 70002L);
    }

    @Test
    @DisplayName("아직 만들어지지 않은 새 그룹(gid 없음) 여러 개는 하나로 합쳐지지 않고 각각 gid 없이 이름으로 간다")
    void getAcceptInfo_sendsEachPendingGroupWithoutGid() {
        String username = "testuser";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        Group vision = Group.builder().groupName("vision-lab").build();
        ReflectionTestUtils.setField(vision, "groupId", 3L);
        Group nlp = Group.builder().groupName("nlp-lab").build();
        ReflectionTestUtils.setField(nlp, "groupId", 5L);
        RequestGroup askedVision = mock(RequestGroup.class);
        when(askedVision.getGroup()).thenReturn(vision);
        RequestGroup askedNlp = mock(RequestGroup.class);
        when(askedNlp.getGroup()).thenReturn(nlp);

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(1L);
        when(request.getContainerImage()).thenReturn(mock(ContainerImage.class));
        User user = mockUserWithGroups();
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);
        when(request.getRequestGroups()).thenReturn(new LinkedHashSet<>(List.of(askedVision, askedNlp)));
        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(portRequestRepository.findByRequestRequestId(1L)).thenReturn(List.of());
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        assertThat(result.groups()).containsExactly(
                new AcceptInfoResponseDTO.GroupDTO(null, "vision-lab"),
                new AcceptInfoResponseDTO.GroupDTO(null, "nlp-lab"));
    }

    @Test
    @DisplayName("groups 필드는 GID와 그룹명을 함께 반환한다")
    void getAcceptInfo_returnsGroupsWithGidAndName() {
        // Given
        String username = "testuser";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);

        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageName()).thenReturn("cuda");
        when(image.getImageVersion()).thenReturn("11.8");

        Group group1 = mock(Group.class);
        when(group1.getUbuntuGid()).thenReturn(10004L);
        when(group1.getGroupName()).thenReturn("hyrn");
        when(group1.getServerName()).thenReturn(FARM);

        Group group2 = mock(Group.class);
        when(group2.getUbuntuGid()).thenReturn(2001L);
        when(group2.getGroupName()).thenReturn("ailab");
        when(group2.getServerName()).thenReturn(FARM);

        // AcceptInfoResponseDTO.groups는 계정(User) 단위 그룹을 읽는다 — request_groups가 아니다.
        UserGroup ug1 = mock(UserGroup.class);
        when(ug1.getGroup()).thenReturn(group1);

        UserGroup ug2 = mock(UserGroup.class);
        when(ug2.getGroup()).thenReturn(group2);

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(1L);
        when(request.getUbuntuUsername()).thenReturn(username);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups(ug1, ug2);
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);

        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(portRequestRepository.findByRequestRequestId(1L)).thenReturn(List.of());
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        // When
        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        // Then
        assertThat(result.groups()).hasSize(2);
        assertThat(result.groups()).extracting(AcceptInfoResponseDTO.GroupDTO::gid)
                .containsExactlyInAnyOrder(10004L, 2001L);
        assertThat(result.groups()).extracting(AcceptInfoResponseDTO.GroupDTO::name)
                .containsExactlyInAnyOrder("hyrn", "ailab");
    }

    @Test
    @DisplayName("gpu_nodes는 노드명, GPU 수, k8s 포맷 CPU/메모리 제한과 메모리 보장량을 반환한다")
    void getAcceptInfo_returnsGpuNodesWithK8sFormat() {
        // Given
        String username = "testuser";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);

        Node node = mock(Node.class);
        when(node.getNodeId()).thenReturn("farm2");
        when(node.serves(resourceGroup)).thenReturn(true);
        when(node.getNumberGpu(resourceGroup)).thenReturn(2);
        when(node.getGpuModels(resourceGroup)).thenReturn(List.of("RTX A5000"));
        when(node.getCpuCoreCount()).thenReturn(4);
        when(node.getMemorySizeGB()).thenReturn(8);
        when(node.getMemoryRequestGB()).thenReturn(4);

        // 보장량을 아직 안 정한 노드: memory_request 는 null 이고 config-server 가 기본값을 쓴다.
        Node legacyNode = mock(Node.class);
        when(legacyNode.getNodeId()).thenReturn("farm6");
        when(legacyNode.serves(resourceGroup)).thenReturn(true);
        when(legacyNode.getCpuCoreCount()).thenReturn(4);
        when(legacyNode.getMemorySizeGB()).thenReturn(8);
        when(legacyNode.getMemoryRequestGB()).thenReturn(null);

        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageName()).thenReturn("cuda");
        when(image.getImageVersion()).thenReturn("11.8");

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(2L);
        when(request.getUbuntuUsername()).thenReturn(username);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups();
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);

        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(portRequestRepository.findByRequestRequestId(2L)).thenReturn(List.of());
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of(node, legacyNode));

        // When
        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        // Then
        assertThat(result.gpu_nodes()).hasSize(2);
        AcceptInfoResponseDTO.GpuNodeDTO gpuNode = result.gpu_nodes().get(0);
        assertThat(gpuNode.node_name()).isEqualTo("farm2");
        assertThat(gpuNode.num_gpu()).isEqualTo(2);
        assertThat(gpuNode.gpu_models()).containsExactly("RTX A5000");
        assertThat(gpuNode.cpu_limit()).isEqualTo("4000m");
        assertThat(gpuNode.memory_limit()).isEqualTo("8192Mi");
        assertThat(gpuNode.memory_request()).isEqualTo("4096Mi");
        assertThat(result.gpu_nodes().get(1).memory_request()).isNull();
    }

    @Test
    @DisplayName("getAcceptInfo는 PortRequests(additional ports)를 additional_ports로 반환한다")
    void getAcceptInfo_returnsAdditionalPortsFromPortRequests() {
        // Given
        String username = "testuser";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);

        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageName()).thenReturn("containerssh-guest");
        when(image.getImageVersion()).thenReturn("ubuntu22.04");

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(1L);
        when(request.getUbuntuUsername()).thenReturn(username);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups();
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);

        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        PortRequests tensorboard = mock(PortRequests.class);
        when(tensorboard.getInternalPort()).thenReturn(6006);
        when(tensorboard.getUsagePurpose()).thenReturn("tensorboard");

        PortRequests webapp = mock(PortRequests.class);
        when(webapp.getInternalPort()).thenReturn(8080);
        when(webapp.getUsagePurpose()).thenReturn("webapp");

        when(portRequestRepository.findByRequestRequestId(1L))
                .thenReturn(List.of(tensorboard, webapp));

        // When
        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        // Then
        assertThat(result).isNotNull();
        assertThat(result.additional_ports()).hasSize(2);

        AcceptInfoResponseDTO.AdditionalPortDTO first = result.additional_ports().get(0);
        assertThat(first.internal_port()).isEqualTo(6006);
        assertThat(first.usage_purpose()).isEqualTo("tensorboard");

        AcceptInfoResponseDTO.AdditionalPortDTO second = result.additional_ports().get(1);
        assertThat(second.internal_port()).isEqualTo(8080);
        assertThat(second.usage_purpose()).isEqualTo("webapp");
    }

    @Test
    @DisplayName("additional_ports에는 external_port 정보가 포함되지 않는다")
    void getAcceptInfo_additionalPortsDoNotContainExternalPort() {
        // Given
        String username = "testuser2";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);

        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageName()).thenReturn("cuda");
        when(image.getImageVersion()).thenReturn("11.8");

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(2L);
        when(request.getUbuntuUsername()).thenReturn(username);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups();
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);

        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                username, FARM, Status.openStatuses()))
                .thenReturn(List.of(request));
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        PortRequests portReq = mock(PortRequests.class);
        when(portReq.getInternalPort()).thenReturn(6006);
        when(portReq.getUsagePurpose()).thenReturn("tensorboard");

        when(portRequestRepository.findByRequestRequestId(2L))
                .thenReturn(List.of(portReq));

        // When
        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        // Then
        assertThat(result.additional_ports()).hasSize(1);
        AcceptInfoResponseDTO.AdditionalPortDTO portDTO = result.additional_ports().get(0);
        assertThat(portDTO.internal_port()).isEqualTo(6006);
        assertThat(portDTO.usage_purpose()).isEqualTo("tensorboard");
    }

    @Test
    @DisplayName("additional_ports가 없으면 빈 리스트를 반환한다")
    void getAcceptInfo_noAdditionalPorts_returnsEmptyList() {
        // Given
        String username = "testuser3";
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        mockRequest(3L, username, resourceGroup);

        // When
        AcceptInfoResponseDTO result = service.getAcceptInfo(FARM, username);

        // Then
        assertThat(result.additional_ports()).isEmpty();
    }

    @ParameterizedTest(name = "status={0}")
    @EnumSource(value = Status.class, names = {"PENDING", "PROCESSING", "FULFILLED", "MIGRATING", "EXPIRING"})
    @DisplayName("getAcceptInfoByRequestId는 살아있는(openStatuses) 신청이면 정보를 반환한다")
    void getAcceptInfoByRequestId_returnsInfo_whenStatusIsOpen(Status status) {
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageName()).thenReturn("cuda");
        when(image.getImageVersion()).thenReturn("11.8");

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(5L);
        when(request.getStatus()).thenReturn(status);
        when(request.getContainerImage()).thenReturn(image);
        User user = mockUserWithGroups();
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getServerName()).thenReturn(FARM);

        when(requestRepository.findById(5L)).thenReturn(Optional.of(request));
        when(portRequestRepository.findByRequestRequestId(5L)).thenReturn(List.of());
        when(nodeRepository.findAllByResourceGroup(resourceGroup)).thenReturn(List.of());

        AcceptInfoResponseDTO result = service.getAcceptInfoByRequestId(FARM, 5L);

        assertThat(result).isNotNull();
        assertThat(result.cluster_id()).isEqualTo(FARM);
    }

    @ParameterizedTest(name = "status={0}")
    @EnumSource(value = Status.class, names = {"DENIED", "DELETED"})
    @DisplayName("취소/만료로 종료된 신청은 requestId로 조회해도 승인 정보를 내주지 않는다 — config-server가 끝난 신청을 근거로 인프라를 구성하면 안 된다")
    void getAcceptInfoByRequestId_throws_whenStatusIsTerminal(Status status) {
        Request request = mock(Request.class);
        when(request.getStatus()).thenReturn(status);
        when(requestRepository.findById(6L)).thenReturn(Optional.of(request));

        assertThatThrownBy(() -> service.getAcceptInfoByRequestId(FARM, 6L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_APPROVAL_NOT_FOUND);

        verifyNoInteractions(portRequestRepository, nodeRepository);
    }

    @Test
    @DisplayName("존재하지 않는 requestId는 USER_APPROVAL_NOT_FOUND를 던진다")
    void getAcceptInfoByRequestId_throws_whenNotFound() {
        when(requestRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getAcceptInfoByRequestId(FARM, 99L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_APPROVAL_NOT_FOUND);
    }

    @Test
    @DisplayName("requestId가 존재해도 호출 클러스터와 저장된 신청 클러스터가 다르면 403 오류로 차단한다")
    void getAcceptInfoByRequestId_rejectsRequestFromAnotherCluster() {
        Request request = mock(Request.class);
        when(request.getStatus()).thenReturn(Status.FULFILLED);
        when(request.getServerName()).thenReturn("LAB");
        when(requestRepository.findById(77L)).thenReturn(Optional.of(request));

        assertThatThrownBy(() -> service.getAcceptInfoByRequestId(FARM, 77L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.REQUEST_CLUSTER_MISMATCH);

        verifyNoInteractions(portRequestRepository, nodeRepository);
    }

    @Test
    @DisplayName("레거시 username 조회도 호출 클러스터에 속한 신청만 허용한다")
    void getAcceptInfo_rejectsUsernameFoundOnlyInAnotherCluster() {
        Request labRequest = mock(Request.class);
        when(requestRepository.findByUbuntuAccountUsernameAndClusterIdAndStatusInOrderByRequestIdDesc(
                "alice", FARM, Status.openStatuses())).thenReturn(List.of());
        when(requestRepository.findByUbuntuAccountUsernameAndStatusInOrderByRequestIdDesc(
                "alice", Status.openStatuses())).thenReturn(List.of(labRequest));

        assertThatThrownBy(() -> service.getAcceptInfo(FARM, "alice"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.REQUEST_CLUSTER_MISMATCH);

        verifyNoInteractions(portRequestRepository, nodeRepository);
    }

    @Test
    @DisplayName("clusterId가 없으면 저장소를 조회하지 않고 내부 인증 오류로 차단한다")
    void getAcceptInfoByRequestId_rejectsMissingCluster() {
        assertThatThrownBy(() -> service.getAcceptInfoByRequestId(" ", 5L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INTERNAL_CLUSTER_AUTHENTICATION_FAILED);

        verifyNoInteractions(requestRepository, portRequestRepository, nodeRepository);
    }

}
