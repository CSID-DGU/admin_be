package DGU_AI_LAB.admin_be.domain.requests.dto.response;

import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.entity.UserGroup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClusterGroupResponseBoundaryTest {

    @Test
    @DisplayName("LAB accept-info는 LAB 그룹만 config-server에 노출한다")
    void acceptInfoForLabHasOnlyLabGroups() {
        Request request = requestOn("LAB");
        User user = request.getUser();
        Group farm = group("FARM", "farm-team", 1005L);
        Group lab = group("LAB", "lab-team", 2005L);
        UserGroup farmMembership = membership(farm);
        UserGroup labMembership = membership(lab);
        when(user.getUserGroups()).thenReturn(new LinkedHashSet<>(List.of(farmMembership, labMembership)));
        when(request.getRequestGroups()).thenReturn(new LinkedHashSet<>());

        AcceptInfoResponseDTO response = AcceptInfoResponseDTO.fromEntity(
                "LAB", request, List.of(), List.of());

        assertThat(response.groups()).containsExactly(new AcceptInfoResponseDTO.GroupDTO(2005L, "lab-team"));
    }

    @Test
    @DisplayName("LAB 컨테이너 정보는 LAB 그룹 GID만 노출한다")
    void containerInfoForLabHasOnlyLabUbuntuGids() {
        Request request = requestOn("LAB");
        User user = request.getUser();
        UserGroup farmMembership = membership(group("FARM", "farm-team", 1005L));
        UserGroup labMembership = membership(group("LAB", "lab-team", 2005L));
        when(user.getUserGroups()).thenReturn(new LinkedHashSet<>(List.of(farmMembership, labMembership)));

        ContainerInfoDTO response = ContainerInfoDTO.fromEntity(request, null, null);

        assertThat(response.ubuntuGids()).containsExactly(2005L);
    }

    @Test
    @DisplayName("LAB 신청 상세는 미리 LAB으로 좁혀 조회한 그룹 GID를 유지한다")
    void saveRequestResponseForLabKeepsScopedUbuntuGids() {
        Request request = requestOn("LAB");

        SaveRequestResponseDTO response = SaveRequestResponseDTO.fromEntityWithPorts(
                request, List.of(), List.of(), List.of(), List.of(1005L, 1006L));

        assertThat(response.ubuntuGids()).containsExactly(1005L, 1006L);
        assertThat(response.resourceGroup().serverName()).isEqualTo("LAB");
    }

    @Test
    @DisplayName("FARM 응답은 기존 공용 그룹 GID를 유지한다")
    void farmResponsesKeepUbuntuGids() {
        Request request = requestOn(User.PRIMARY_SERVER);
        Group group = mock(Group.class);
        when(group.getUbuntuGid()).thenReturn(1005L);
        when(group.getServerName()).thenReturn("FARM");
        UserGroup membership = mock(UserGroup.class);
        when(membership.getGroup()).thenReturn(group);
        when(request.getUser().getUserGroups()).thenReturn(new LinkedHashSet<>(List.of(membership)));

        assertThat(ContainerInfoDTO.fromEntity(request, null, null).ubuntuGids()).containsExactly(1005L);
        assertThat(SaveRequestResponseDTO.fromEntityWithPorts(
                request, List.of(), List.of(), List.of(), List.of(1005L)).ubuntuGids()).containsExactly(1005L);
    }

    private static Group group(String serverName, String name, Long gid) {
        return new Group(serverName, name, gid);
    }

    private static UserGroup membership(Group group) {
        UserGroup membership = mock(UserGroup.class);
        when(membership.getGroup()).thenReturn(group);
        return membership;
    }

    private static Request requestOn(String clusterId) {
        User user = mock(User.class);
        when(user.getUserId()).thenReturn(1L);
        when(user.getName()).thenReturn("alice");

        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        when(resourceGroup.getRsgroupId()).thenReturn(3);
        when(resourceGroup.getResourceGroupName()).thenReturn("GPU");
        // ResourceGroup은 나중에 바뀔 수 있다. 응답 경계는 Request의 고정 clusterId로 판단해야 한다.
        when(resourceGroup.getServerName()).thenReturn(User.PRIMARY_SERVER);

        ContainerImage image = mock(ContainerImage.class);
        when(image.getImageId()).thenReturn(4L);
        when(image.getImageName()).thenReturn("cuda");
        when(image.getImageVersion()).thenReturn("12.4");

        Request request = mock(Request.class);
        when(request.getRequestId()).thenReturn(9L);
        when(request.getServerName()).thenReturn(clusterId);
        when(request.getUser()).thenReturn(user);
        when(request.getResourceGroup()).thenReturn(resourceGroup);
        when(request.getContainerImage()).thenReturn(image);
        when(request.getUbuntuUsername()).thenReturn("alice");
        return request;
    }
}
