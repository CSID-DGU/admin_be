package DGU_AI_LAB.admin_be.domain.monitoring.service;

import DGU_AI_LAB.admin_be.domain.monitoring.client.PrometheusClient;
import DGU_AI_LAB.admin_be.domain.monitoring.client.PrometheusClient.Sample;
import DGU_AI_LAB.admin_be.domain.monitoring.dto.response.MyGpuUsageResponseDTO;
import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import DGU_AI_LAB.admin_be.domain.nodes.repository.NodeRepository;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MyGpuUsageServiceTest {

    @Mock PrometheusClient prometheus;
    @Mock RequestRepository requestRepository;
    @Mock NodeRepository nodeRepository;
    @InjectMocks MyGpuUsageService service;

    private static final String C_MINE = "a".repeat(64);
    private static final String C_BOB = "b".repeat(64);
    private static final String C_AMY = "c".repeat(64);
    private static final String C_DOCKER = "d".repeat(64);
    private static final String C_UNKNOWN = "e".repeat(64);

    private Request request(Long userId, String pod, String node) {
        User user = mock(User.class);
        when(user.getUserId()).thenReturn(userId);
        when(user.getUbuntuUsername()).thenReturn("u" + userId);
        Request r = mock(Request.class);
        when(r.getUser()).thenReturn(user);
        when(r.getPodName()).thenReturn(pod);
        when(r.getNodeName()).thenReturn(node);
        when(r.getStatus()).thenReturn(Status.FULFILLED);
        when(r.getServerName()).thenReturn("FARM");
        when(r.getUbuntuUsername()).thenReturn("u" + userId);
        when(r.getRequestId()).thenReturn(userId);
        return r;
    }

    @org.junit.jupiter.api.BeforeEach
    void exporterUpByDefault() {
        // 대부분의 테스트는 exporter가 이 노드에서 프로세스 목록을 읽고 있다고 가정한다.
        when(prometheus.querySeries(contains("gpu_process_metrics_up"))).thenReturn(List.of(
                s(1, "hostname", "FARM6")));
        Node farmNode = nodeIn("FARM", List.of());
        when(nodeRepository.findByIdWithGpus(anyString())).thenReturn(Optional.of(farmNode));
    }

    private Node nodeIn(String clusterId, List<String> gpuModels) {
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        when(resourceGroup.getServerName()).thenReturn(clusterId);
        Node node = mock(Node.class);
        when(node.getResourceGroup()).thenReturn(resourceGroup);
        when(node.getGpuModels()).thenReturn(gpuModels);
        return node;
    }

    private static Sample s(double v, String... kv) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return new Sample(m, v);
    }

    @Test
    @DisplayName("내 프로세스는 전부, 다른 사용자는 사람 수와 메모리 합계만 담고 식별 정보는 응답에 없다")
    void aggregatesOthersWithoutIdentity() throws Exception {
        Request mine = request(1L, "pod-mine", "node-a");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(mine));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_GPU_UTIL"))).thenReturn(List.of(
                s(40, "UUID", "GPU-1", "gpu", "0", "modelName", "RTX 3090"),
                s(5, "UUID", "GPU-2", "gpu", "1", "modelName", "RTX 3090")));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_FB_USED"))).thenReturn(List.of(
                s(10240, "UUID", "GPU-1"), s(0, "UUID", "GPU-2")));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_FB_FREE"))).thenReturn(List.of(
                s(14336, "UUID", "GPU-1"), s(24576, "UUID", "GPU-2")));
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenReturn(List.of(
                s(2 * 1048576.0, "gpu_uuid", "GPU-1", "container_id", C_MINE, "pid", "11", "process_name", "/usr/bin/python"),
                s(3 * 1048576.0, "gpu_uuid", "GPU-1", "container_id", C_BOB, "pid", "22", "process_name", "/home/bob/train"),
                s(4 * 1048576.0, "gpu_uuid", "GPU-1", "container_id", C_BOB, "pid", "23", "process_name", "/home/bob/eval"),
                s(1 * 1048576.0, "gpu_uuid", "GPU-1", "container_id", C_AMY, "pid", "33", "process_name", "/home/amy/a"),
                // 옛 Docker 컨테이너(사용자 dave)와 소유자를 못 찾는 컨테이너도 다른 사용자로 센다.
                s(5 * 1048576.0, "gpu_uuid", "GPU-1", "container_id", C_DOCKER, "pid", "44", "process_name", "/home/dave/x"),
                s(6 * 1048576.0, "gpu_uuid", "GPU-1", "container_id", C_UNKNOWN, "pid", "55", "process_name", "/x")));
        when(prometheus.querySeries(contains("gpu_process_elapsed_seconds"))).thenReturn(List.of(
                s(3600, "gpu_uuid", "GPU-1", "container_id", C_MINE, "pid", "11")));
        when(prometheus.querySeries(contains("kube_pod_container_info"))).thenReturn(List.of(
                s(1, "container_id", "containerd://" + C_MINE, "pod", "pod-mine"),
                s(1, "container_id", "containerd://" + C_BOB, "pod", "pod-secret-x"),
                s(1, "container_id", "containerd://" + C_AMY, "pod", "pod-secret-y")));
        when(prometheus.querySeries(contains("docker_gpu_user_container_info"))).thenReturn(List.of(
                s(1, "container_id", C_DOCKER.substring(0, 12), "gpu_uuid", "GPU-1", "ubuntu_username", "dave")));
        Request bob = request(2L, "pod-secret-x", "node-a");
        Request amy = request(3L, "pod-secret-y", "node-a");
        when(requestRepository.findAllByPodNameInAndClusterIdAndNodeNameAndStatusIn(
                anyCollection(), anyString(), anyString(), anyCollection())).thenReturn(List.of(mine, bob, amy));

        // 내 Pod의 RAM(512MiB)만 응답에 담긴다. 다른 사용자 Pod의 RAM은 어디에도 나오지 않는다.
        when(prometheus.querySeries(contains("pod=\"pod-mine\""))).thenReturn(List.of(s(512 * 1048576.0)));
        when(prometheus.querySeries(contains("sum by (pod)"))).thenReturn(List.of(
                s(512 * 1048576.0, "pod", "pod-mine"), s(777 * 1048576.0, "pod", "pod-secret-x")));

        MyGpuUsageResponseDTO dto = service.getMyGpuUsage(10L, 1L);

        assertThat(dto.myRamMiB()).isEqualTo(512.0);
        assertThat(dto.gpus()).hasSize(2);
        MyGpuUsageResponseDTO.Gpu g0 = dto.gpus().get(0);
        assertThat(g0.utilizationPercent()).isEqualTo(40);
        assertThat(g0.memoryTotalMiB()).isEqualTo(24576);
        assertThat(g0.myProcesses()).containsExactly(new MyGpuUsageResponseDTO.Process("python", 3600, 2));
        assertThat(g0.otherUserCount()).isEqualTo(4);
        assertThat(g0.otherMemoryMiB()).isEqualTo(19);
        assertThat(dto.gpus().get(1).otherUserCount()).isZero();

        String json = new ObjectMapper().writeValueAsString(dto);
        assertThat(json).doesNotContain("secret").doesNotContain("bob").doesNotContain("amy")
                .doesNotContain("train").doesNotContain("dave").doesNotContain("\"pid\"").doesNotContain("777");
    }

    @Test
    @DisplayName("Pod 소유자는 FARM 기본 유저네임이 아니라 신청 클러스터의 유저네임으로 식별한다")
    void ownerResolutionUsesRequestClusterUsername() {
        Request labRequest = request(1L, "pod-lab", "lab-node");
        when(labRequest.getServerName()).thenReturn("LAB");
        User labUser = labRequest.getUser();
        when(labUser.getUbuntuUsername()).thenReturn("farm-alice");
        when(labRequest.getUbuntuUsername()).thenReturn("lab-alice");
        Node labNode = nodeIn("LAB", List.of());
        when(nodeRepository.findByIdWithGpus("lab-node")).thenReturn(Optional.of(labNode));
        stubGpu("GPU-1", "0", "m", 1);
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenReturn(List.of(
                s(1048576.0, "gpu_uuid", "GPU-1", "container_id", C_MINE, "pid", "11")));
        when(prometheus.querySeries(contains("gpu_process_elapsed_seconds"))).thenReturn(List.of());
        when(prometheus.querySeries(contains("kube_pod_container_info"))).thenReturn(List.of(
                s(1, "container_id", "containerd://" + C_MINE, "pod", "pod-lab")));
        when(prometheus.querySeries(contains("sum by (pod)"))).thenReturn(List.of());
        when(requestRepository.findAllByPodNameInAndClusterIdAndNodeNameAndStatusIn(
                anyCollection(), anyString(), anyString(), anyCollection())).thenReturn(List.of(labRequest));

        MyGpuUsageService.Snapshot snapshot = service.snapshot("lab-node");
        MyGpuUsageService.Owner owner = snapshot.podOwnerByContainer().get(C_MINE);

        assertThat(MyGpuUsageService.ownerKey(labRequest)).isEqualTo("lab-alice");
        assertThat(owner.key()).isEqualTo("lab-alice");
        assertThat(owner.ubuntuUsername()).isEqualTo("lab-alice");
    }

    @Test
    @DisplayName("FARM과 LAB에 같은 Pod 이름이 있어도 LAB 신청은 LAB 노드의 소유자만 사용한다")
    void samePodNameAcrossClustersStaysInRequestClusterAndNode() {
        Request lab = request(1L, "shared-pod", "lab1");
        when(lab.getServerName()).thenReturn("LAB");
        when(lab.getUbuntuUsername()).thenReturn("lab-alice");
        Request farm = request(2L, "shared-pod", "farm1");
        when(farm.getUbuntuUsername()).thenReturn("farm-bob");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(lab));
        Node labNode = nodeIn("LAB", List.of());
        when(nodeRepository.findByIdWithGpus("lab1")).thenReturn(Optional.of(labNode));
        stubGpu("GPU-1", "0", "m", 1);
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenReturn(List.of(
                s(1048576.0, "gpu_uuid", "GPU-1", "container_id", C_MINE, "pid", "11", "process_name", "python")));
        when(prometheus.querySeries(contains("gpu_process_elapsed_seconds"))).thenReturn(List.of());
        when(prometheus.querySeries(contains("kube_pod_container_info"))).thenReturn(List.of(
                s(1, "container_id", "containerd://" + C_MINE, "pod", "shared-pod")));
        // 저장소가 잘못된 범위의 행을 함께 돌려줘도 서비스의 scope key가 FARM 행을 버린다.
        when(requestRepository.findAllByPodNameInAndClusterIdAndNodeNameAndStatusIn(
                anyCollection(), anyString(), anyString(), anyCollection())).thenReturn(List.of(farm, lab));

        MyGpuUsageResponseDTO.Gpu gpu = service.getMyGpuUsage(10L, 1L).gpus().get(0);

        assertThat(gpu.myProcesses()).hasSize(1);
        assertThat(gpu.otherUserCount()).isZero();
        verify(requestRepository).findAllByPodNameInAndClusterIdAndNodeNameAndStatusIn(
                eq(Set.of("shared-pod")), eq("LAB"), eq("lab1"), eq(Status.activeStatuses()));
        verify(prometheus).querySeries(
                "gpu_process_memory_used_bytes{gpu_uuid=~\"GPU-1\",hostname=~\"(?i)lab1([.].*)?\"}");
        verify(prometheus).querySeries(
                "gpu_process_elapsed_seconds{gpu_uuid=~\"GPU-1\",hostname=~\"(?i)lab1([.].*)?\"}");
        verify(prometheus).querySeries(
                "kube_pod_container_info{container_id=~\".+://(" + C_MINE + ")\",node=~\"(?i)lab1([.].*)?\"}");
        verify(prometheus).querySeries(
                "sum by (pod) (container_memory_working_set_bytes{pod=~\"shared-pod\",node=~\"(?i)lab1([.].*)?\",container!=\"\",container!=\"POD\"})");
        verify(prometheus).querySeries(
                "sum(container_memory_working_set_bytes{pod=\"shared-pod\",node=~\"(?i)lab1([.].*)?\",container!=\"\",container!=\"POD\"})");
    }

    @Test
    @DisplayName("Request 클러스터와 등록 노드 클러스터가 다르면 Prometheus를 조회하지 않는다")
    void requestAndNodeClusterMismatchFailsClosed() {
        Request lab = request(1L, "pod-lab", "farm6");
        when(lab.getServerName()).thenReturn("LAB");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(lab));
        Node farmNode = nodeIn("FARM", List.of());
        when(nodeRepository.findByIdWithGpus("farm6")).thenReturn(Optional.of(farmNode));

        assertThatThrownBy(() -> service.getMyGpuUsage(10L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        verifyNoInteractions(prometheus);
    }

    @Test
    @DisplayName("RAM 조회가 실패해도 GPU 정보는 주고 myRamMiB만 null이다")
    void ramFailureDoesNotBreakGpuView() {
        Request mine = request(1L, "pod-mine", "node-a");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(mine));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_GPU_UTIL"))).thenReturn(List.of(
                s(40, "UUID", "GPU-1", "gpu", "0", "modelName", "RTX 3090")));
        when(prometheus.querySeries(contains("container_memory_working_set_bytes"))).thenThrow(new RuntimeException("down"));

        MyGpuUsageResponseDTO dto = service.getMyGpuUsage(10L, 1L);

        assertThat(dto.myRamMiB()).isNull();
        assertThat(dto.gpus()).hasSize(1);
    }

    @Test
    @DisplayName("남의 신청이면 거부한다")
    void rejectsOthersRequest() {
        Request other = mock(Request.class);
        User u = mock(User.class);
        when(u.getUserId()).thenReturn(2L);
        when(other.getUser()).thenReturn(u);
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> service.getMyGpuUsage(10L, 1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("실행 중(FULFILLED)이 아닌 신청은 pod·node가 남아 있어도 조회하지 못한다")
    void rejectsNonFulfilled() {
        Request deleted = request(1L, "pod-old", "node-a");
        when(deleted.getStatus()).thenReturn(Status.DELETED);
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(deleted));

        assertThatThrownBy(() -> service.getMyGpuUsage(10L, 1L)).isInstanceOf(BusinessException.class);
        org.mockito.Mockito.verifyNoInteractions(prometheus);
    }

    private void stubGpu(String uuid, String idx, String model, double util) {
        when(prometheus.querySeries(contains("DCGM_FI_DEV_GPU_UTIL"))).thenReturn(List.of(
                s(util, "UUID", uuid, "gpu", idx, "modelName", model)));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_FB_USED"))).thenReturn(List.of(s(1, "UUID", uuid)));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_FB_FREE"))).thenReturn(List.of(s(1, "UUID", uuid)));
    }

    @Test
    @DisplayName("프로세스 지표만 실패하면 GPU는 보이되 processesAvailable=false로 '모름'을 알린다")
    void processFailureIsFlagged() {
        Request r = request(1L, "p", "farm6");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        stubGpu("GPU-1", "0", "NVIDIA RTX A5000", 3);
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenThrow(new RuntimeException("down"));

        MyGpuUsageResponseDTO dto = service.getMyGpuUsage(10L, 1L);

        assertThat(dto.gpus()).hasSize(1);
        assertThat(dto.processesAvailable()).isFalse();
    }

    @Test
    @DisplayName("exporter의 gpu_process_metrics_up 시리즈가 없거나 0이면 processesAvailable=false, 있으면 true")
    void processesAvailableFollowsExporterMarker() {
        Request r = request(1L, "p", "farm6");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        stubGpu("GPU-1", "0", "m", 1);
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenReturn(List.of());

        // 지표는 있는데 프로세스가 없을 뿐: 사용 가능
        assertThat(service.getMyGpuUsage(10L, 1L).processesAvailable()).isTrue();
        // 선택자는 실제 exporter 라벨(hostname=FARM6)을 대소문자 구분 없이 찾는다.
        org.mockito.Mockito.verify(prometheus).querySeries(
                "gpu_process_metrics_up{hostname=~\"(?i)farm6([.].*)?\"}");

        // exporter가 없거나 옛 버전이라 시리즈 자체가 없음
        when(prometheus.querySeries(contains("gpu_process_metrics_up"))).thenReturn(List.of());
        assertThat(new MyGpuUsageService(prometheus, requestRepository, nodeRepository)
                .getMyGpuUsage(10L, 1L).processesAvailable()).isFalse();

        // 프로세스 목록 읽기 실패(0)
        when(prometheus.querySeries(contains("gpu_process_metrics_up"))).thenReturn(List.of(s(0, "hostname", "FARM6")));
        assertThat(new MyGpuUsageService(prometheus, requestRepository, nodeRepository)
                .getMyGpuUsage(10L, 1L).processesAvailable()).isFalse();
    }

    @Test
    @DisplayName("노드에 등록된 모델의 GPU만 보이고, 신청 노드가 카탈로그에 없으면 조회를 거절한다")
    void filtersGpusByNodeModels() {
        Request r = request(1L, "p", "farm6");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_GPU_UTIL"))).thenReturn(List.of(
                s(1, "UUID", "GPU-1", "gpu", "0", "modelName", "NVIDIA GeForce RTX 3090"),
                s(1, "UUID", "GPU-2", "gpu", "1", "modelName", "NVIDIA RTX A5000")));
        Node node = nodeIn("FARM", List.of("RTX 3090"));
        when(nodeRepository.findByIdWithGpus("farm6")).thenReturn(Optional.of(node));

        assertThat(service.getMyGpuUsage(10L, 1L).gpus()).extracting(MyGpuUsageResponseDTO.Gpu::index).containsExactly(0);

        when(nodeRepository.findByIdWithGpus("farm6")).thenReturn(Optional.empty());
        MyGpuUsageService fresh = new MyGpuUsageService(prometheus, requestRepository, nodeRepository);
        assertThatThrownBy(() -> fresh.getMyGpuUsage(10L, 1L)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("종류가 섞인 노드에서는 신청한 리소스 그룹의 GPU 종류만 보인다")
    void filtersGpusByRequestResourceGroupOnMixedNode() {
        Request r = request(1L, "p", "lab5");
        when(r.getServerName()).thenReturn("LAB");
        ResourceGroup pro = mock(ResourceGroup.class);
        when(r.getResourceGroup()).thenReturn(pro);
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_GPU_UTIL"))).thenReturn(List.of(
                s(1, "UUID", "GPU-A", "gpu", "0", "modelName", "NVIDIA RTX A6000"),
                s(1, "UUID", "GPU-P", "gpu", "3", "modelName", "NVIDIA RTX PRO 5000 72GB Blackwell")));
        Node node = nodeIn("LAB", List.of("RTX A6000", "RTX PRO 5000 72GB Blackwell"));
        when(node.getGpuModels(pro)).thenReturn(List.of("RTX PRO 5000 72GB Blackwell"));
        when(nodeRepository.findByIdWithGpus("lab5")).thenReturn(Optional.of(node));

        assertThat(service.getMyGpuUsage(10L, 1L).gpus()).extracting(MyGpuUsageResponseDTO.Gpu::index).containsExactly(3);
    }

    @Test
    @DisplayName("신청 그룹의 GPU가 노드에 없으면 노드의 등록 종류로 거른다")
    void fallsBackToNodeModelsWhenGroupHasNoGpuOnNode() {
        Node node = nodeIn("LAB", List.of("RTX A6000"));
        ResourceGroup other = mock(ResourceGroup.class);
        when(node.getGpuModels(other)).thenReturn(List.of());
        assertThat(MyGpuUsageService.requestModels(node, other)).containsExactly("RTX A6000");
        assertThat(MyGpuUsageService.requestModels(node, null)).containsExactly("RTX A6000");
    }

    @Test
    @DisplayName("DCGM Hostname 선택자는 실제 라벨(farm6)에 대소문자·FQDN 차이를 허용하고 위험 문자는 이스케이프한다")
    void hostSelectorFormat() {
        assertThat(MyGpuUsageService.hostSelector("Hostname", "farm6")).isEqualTo("{Hostname=~\"(?i)farm6([.].*)?\"}");
        assertThat(MyGpuUsageService.hostSelector("Hostname", "a.b")).isEqualTo("{Hostname=~\"(?i)a[.]b([.].*)?\"}");
        assertThat(MyGpuUsageService.hostSelector("Hostname", "x\"y")).isEqualTo("{Hostname=\"x\\\"y\"}");
        assertThat(MyGpuUsageService.normalizeModel("NVIDIA GeForce RTX 3090")).isEqualTo("RTX 3090");
        assertThat(MyGpuUsageService.normalizeModel("RTX 3090 Ti")).isNotEqualTo("RTX 3090");
    }

    @Test
    @DisplayName("컨테이너 ID가 없는 프로세스는 PID별로 세고, 같은 컨테이너 ID 없는 것끼리 한 명으로 뭉치지 않는다")
    void missingContainerIdCountedByPid() {
        Request r = request(1L, "p", "farm6");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        stubGpu("GPU-1", "0", "m", 1);
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenReturn(List.of(
                s(1048576.0, "gpu_uuid", "GPU-1", "pid", "1"),
                s(1048576.0, "gpu_uuid", "GPU-1", "pid", "2"),
                s(1048576.0, "gpu_uuid", "GPU-1")));

        MyGpuUsageResponseDTO.Gpu g = service.getMyGpuUsage(10L, 1L).gpus().get(0);

        assertThat(g.otherUserCount()).isEqualTo(2);
        assertThat(g.otherMemoryMiB()).isEqualTo(3);
    }

    @Test
    @DisplayName("Docker 소유자는 같은 GPU 시계열일 때만 단축 ID로 맞춘다")
    void dockerOwnerMustMatchGpu() {
        Request r = request(1L, "p", "farm6");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        stubGpu("GPU-1", "0", "m", 1);
        when(prometheus.querySeries(contains("gpu_process_memory_used_bytes"))).thenReturn(List.of(
                s(1048576.0, "gpu_uuid", "GPU-1", "container_id", C_DOCKER, "pid", "9")));
        // 같은 단축 ID이지만 다른 GPU의 시계열이면 소유자로 보지 않는다.
        when(prometheus.querySeries(contains("docker_gpu_user_container_info"))).thenReturn(List.of(
                s(1, "container_id", C_DOCKER.substring(0, 12), "gpu_uuid", "GPU-OTHER", "ubuntu_username", "u1")));

        MyGpuUsageResponseDTO.Gpu g = service.getMyGpuUsage(10L, 1L).gpus().get(0);

        assertThat(g.myProcesses()).isEmpty();
        assertThat(g.otherUserCount()).isEqualTo(1);
        verify(prometheus).querySeries(
                "docker_gpu_user_container_info{container_id=~\"" + C_DOCKER.substring(0, 12) +
                        "\",hostname=~\"(?i)farm6([.].*)?\"}");
    }

    @Test
    @DisplayName("같은 노드를 짧은 시간에 다시 부르면 Prometheus를 다시 부르지 않는다")
    void cachesPerNode() {
        Request r = request(1L, "p", "farm6");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        stubGpu("GPU-1", "0", "m", 1);

        service.getMyGpuUsage(10L, 1L);
        service.getMyGpuUsage(10L, 1L);

        org.mockito.Mockito.verify(prometheus, org.mockito.Mockito.times(1)).querySeries(contains("DCGM_FI_DEV_GPU_UTIL"));
    }

    @Test
    @DisplayName("Pod가 아직 없으면 빈 목록")
    void noPodMeansEmpty() {
        Request r = request(1L, null, null);
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));

        assertThat(service.getMyGpuUsage(10L, 1L).gpus()).isEmpty();
    }

    @Test
    @DisplayName("GPU 지표 조회가 실패하면 오류")
    void metricsFailureMeansEmpty() {
        Request r = request(1L, "p", "node-a");
        when(requestRepository.findByIdWithUser(10L)).thenReturn(Optional.of(r));
        when(prometheus.querySeries(contains("DCGM_FI_DEV_GPU_UTIL"))).thenThrow(new RuntimeException("down"));

        // 빈 목록('GPU 없음')으로 숨기지 않고 오류로 알린다.
        assertThatThrownBy(() -> service.getMyGpuUsage(10L, 1L)).isInstanceOf(BusinessException.class);
    }
}
