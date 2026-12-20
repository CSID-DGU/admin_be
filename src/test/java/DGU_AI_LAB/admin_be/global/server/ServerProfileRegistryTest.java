package DGU_AI_LAB.admin_be.global.server;

import DGU_AI_LAB.admin_be.global.server.ServerProfileProperties.PortForwarding;
import DGU_AI_LAB.admin_be.global.server.ServerProfileProperties.Server;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServerProfileRegistryTest {

    private static final String FARM_WEBHOOK = "https://hooks.slack.com/farm";

    private static ServerProfileRegistry registry(Map<String, Server> servers) {
        return new ServerProfileRegistry(new ServerProfileProperties(servers),
                new MockEnvironment().withProperty("slack-webhook-url.farm-admin", FARM_WEBHOOK));
    }

    private static final Server FARM = new Server("farm.example.org", "farm-admin", null,
            new PortForwarding(30000, 9300, 80));
    private static final Server LAB = new Server("lab.example.org", "lab-admin", null,
            new PortForwarding(30130, 9400, 2638));

    @Test
    @DisplayName("서버 이름은 대소문자·앞뒤 공백을 가리지 않고 찾는다")
    void lookupIsCaseInsensitive() {
        ServerProfileRegistry registry = registry(Map.of("FARM", FARM));

        assertThat(registry.publicHost(" farm ")).contains("farm.example.org");
        assertThat(registry.requestWebhookUrl("Farm")).contains(FARM_WEBHOOK);
    }

    @Test
    @DisplayName("신청서 채널 ID는 적어 둔 서버만 돌려주고, 없거나 비어 있으면 빈 값이다")
    void requestChannelIdIsOptional() {
        Map<String, Server> servers = Map.of("FARM", FARM, "LAB", new Server("lab.example.org", "lab-admin", null, null));
        ServerProfileRegistry registry = new ServerProfileRegistry(new ServerProfileProperties(servers),
                new MockEnvironment()
                        .withProperty("slack-webhook-url.farm-admin", FARM_WEBHOOK)
                        .withProperty("slack-webhook-url.lab-admin", "https://hooks.slack.com/lab")
                        .withProperty("slack-channel-id.farm-admin", "C0FARM")
                        .withProperty("slack-channel-id.lab-admin", " "));

        assertThat(registry.requestChannelId("farm")).contains("C0FARM");
        assertThat(registry.requestChannelId("LAB")).isEmpty();
        assertThat(registry.requestChannelId("nowhere")).isEmpty();
    }

    @Test
    @DisplayName("모르는 서버·null은 빈 값을 돌려주고 포트는 그대로 둔다")
    void unknownServerYieldsEmpty() {
        ServerProfileRegistry registry = registry(Map.of("FARM", FARM));

        assertThat(registry.publicHost("LAB")).isEmpty();
        assertThat(registry.requestWebhookUrl(null)).isEmpty();
        assertThat(registry.publicPort("LAB", "30022")).isEqualTo("30022");
    }

    @Test
    @DisplayName("포워딩 대역 안의 NodePort만 같은 오프셋의 공인 포트로 바꾼다")
    void publicPortMapsOnlyInsideBand() {
        ServerProfileRegistry registry = registry(Map.of("FARM", FARM));

        assertThat(registry.publicPort("FARM", "30000")).isEqualTo("9300");
        assertThat(registry.publicPort("FARM", "30079")).isEqualTo("9379");
        assertThat(registry.publicPort("FARM", "30080")).isEqualTo("30080");
        assertThat(registry.publicPort("FARM", "29999")).isEqualTo("29999");
        assertThat(registry.publicPort("FARM", "")).isEmpty();
    }

    @Test
    @DisplayName("LAB 사용자 NodePort 전 구간을 9400부터 같은 오프셋으로 안내한다")
    void labPublicPortMapsTheDedicatedBand() {
        ServerProfileRegistry registry = new ServerProfileRegistry(
                new ServerProfileProperties(Map.of("FARM", FARM, "LAB", LAB)),
                new MockEnvironment()
                        .withProperty("slack-webhook-url.farm-admin", FARM_WEBHOOK)
                        .withProperty("slack-webhook-url.lab-admin", "https://hooks.slack.com/lab"));

        assertThat(registry.publicPort("LAB", "30130")).isEqualTo("9400");
        assertThat(registry.publicPort("LAB", "32767")).isEqualTo("12037");
        assertThat(registry.publicPort("LAB", "30129")).isEqualTo("30129");
    }

    @Test
    @DisplayName("포워딩 구성이 없는 서버는 NodePort를 그대로 안내한다")
    void noForwardingKeepsNodePort() {
        ServerProfileRegistry registry = registry(Map.of("FARM", new Server("farm.example.org", "farm-admin", null, null)));

        assertThat(registry.publicPort("FARM", "30022")).isEqualTo("30022");
    }

    @Test
    @DisplayName("request-channel이 없으면 신청서도 관리 채널로 가고, 있으면 신청서만 그 채널로 간다")
    void requestChannelDefaultsToAdminChannel() {
        assertThat(registry(Map.of("FARM", FARM)).requestWebhookUrl("farm")).contains(FARM_WEBHOOK);

        ServerProfileRegistry split = new ServerProfileRegistry(
                new ServerProfileProperties(Map.of("FARM", new Server("farm.example.org", "farm-admin", "farm-request", null))),
                new MockEnvironment().withProperty("slack-webhook-url.farm-admin", FARM_WEBHOOK)
                        .withProperty("slack-webhook-url.farm-request", "https://hooks.example/request"));
        assertThat(split.requestWebhookUrl("FARM")).contains("https://hooks.example/request");
    }

    @Test
    @DisplayName("request-channel이 가리키는 webhook 설정이 없으면 기동 단계에서 실패한다")
    void missingRequestWebhookFailsFast() {
        Map<String, Server> servers = Map.of("FARM", new Server("farm.example.org", "farm-admin", "farm-request", null));

        assertThatThrownBy(() -> registry(servers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("slack-webhook-url.farm-request");
    }

    @Test
    @DisplayName("extension-channel은 선택이고, 가리키는 webhook 설정이 없으면 기동 단계에서 실패한다")
    void extensionChannelIsOptionalButChecked() {
        assertThat(registry(Map.of("FARM", FARM)).extensionWebhookUrl("FARM")).isEmpty();
        assertThat(registry(Map.of("FARM", FARM)).extensionChannelId("FARM")).isEmpty();

        Map<String, Server> servers = Map.of("FARM",
                new Server("farm.example.org", "farm-admin", null, null, null, "farm-inquiry"));
        assertThatThrownBy(() -> registry(servers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("slack-webhook-url.farm-inquiry");
    }

    @Test
    @DisplayName("admin-channel이 가리키는 webhook 설정이 없으면 기동 단계에서 실패한다")
    void missingWebhookFailsFast() {
        Map<String, Server> servers = Map.of("LAB", new Server("lab.example.org", "lab-admin", null, null));

        assertThatThrownBy(() -> registry(servers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("slack-webhook-url.lab-admin");
    }

    @Test
    @DisplayName("대소문자만 다른 서버 이름이 겹치면 기동 단계에서 실패한다")
    void duplicateNamesFailFast() {
        Map<String, Server> servers = Map.of("FARM", FARM, "farm", FARM);

        assertThatThrownBy(() -> registry(servers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("겹친다");
    }
}
