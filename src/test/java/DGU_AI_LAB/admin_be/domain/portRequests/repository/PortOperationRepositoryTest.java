package DGU_AI_LAB.admin_be.domain.portRequests.repository;

import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.portRequests.entity.PortOperation;
import DGU_AI_LAB.admin_be.domain.portRequests.entity.PortOperationStatus;
import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeType;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class PortOperationRepositoryTest {

    @Autowired
    private PortOperationRepository repository;

    @Autowired
    private TestEntityManager em;

    @Test
    @DisplayName("진행 중인 작업은 트랜잭션이 끝난 뒤에도 신청의 서버를 읽을 수 있다 — 결과 조회기가 그렇게 쓴다")
    void findAllByStatus_fetchesRequestForUseOutsideTransaction() {
        User user = em.persist(User.builder()
                .email("port-op@dgu.ac.kr").password("encoded").name("포트").studentId("2021007777")
                .phone("010-7777-0000").department("컴퓨터공학과").build());
        ResourceGroup group = em.persist(ResourceGroup.builder()
                .resourceGroupName("Port Test").description("포트 시험용").serverName("FARM").build());
        ContainerImage image = em.persist(ContainerImage.builder()
                .imageName("port-test-image").imageVersion("1").cudaVersion("11.8").description("포트 시험용").build());
        Request request = em.persist(Request.builder()
                .expiresAt(LocalDateTime.now().plusDays(30)).usagePurpose("포트 시험").formAnswers("{}")
                .user(user).resourceGroup(group).containerImage(image).build());
        ChangeRequest change = em.persist(ChangeRequest.builder()
                .request(request).changeType(ChangeType.PORT).oldValue("[]").newValue("[]").reason("포트 시험")
                .requestedBy(user).build());
        PortOperation operation = new PortOperation(change, request, user);
        ReflectionTestUtils.setField(operation, "podName", "ailab-port-1");
        em.persist(operation);
        em.flush();
        em.clear();

        List<PortOperation> found = repository.findAllByStatus(PortOperationStatus.PROCESSING);
        em.clear(); // 트랜잭션이 끝난 것처럼 엔티티를 떼어 낸다.

        assertThat(found).singleElement()
                .satisfies(o -> assertThat(o.getRequest().getServerName()).isEqualTo("FARM"));
    }
}
