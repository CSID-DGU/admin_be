package DGU_AI_LAB.admin_be.global.server;

import DGU_AI_LAB.admin_be.global.server.ServerProfileProperties.PortForwarding;
import DGU_AI_LAB.admin_be.global.server.ServerProfileProperties.Server;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * serverName으로 {@link ServerProfileProperties}의 서버 정보를 찾는다. 이름은 대소문자를 가리지 않는다
 * (DB의 server_name과 설정 키의 표기가 달라도 같은 서버로 본다). 모르는 서버는 빈 값으로 돌려주고,
 * 무엇으로 대신할지는 호출부가 정한다.
 */
@Component
@EnableConfigurationProperties(ServerProfileProperties.class)
public class ServerProfileRegistry {

    static final String WEBHOOK_PREFIX = "slack-webhook-url.";
    static final String CHANNEL_ID_PREFIX = "slack-channel-id.";

    /** 설정에 문의 폼이 하나도 없을 때 쓰는 주소. 서버별 폼이 생기기 전부터 모든 안내에 들어가던 폼이다. */
    static final String FALLBACK_INQUIRY_FORM_URL = "https://forms.gle/nACaxj2UeJF56V2i7";

    private final Map<String, Server> servers = new HashMap<>();
    private final Environment environment;
    private final String defaultInquiryFormUrl;

    public ServerProfileRegistry(ServerProfileProperties properties, Environment environment) {
        this.environment = environment;
        this.defaultInquiryFormUrl = isBlank(properties.inquiryFormUrl())
                ? FALLBACK_INQUIRY_FORM_URL : properties.inquiryFormUrl().trim();
        properties.servers().forEach((name, server) -> {
            if (servers.put(normalize(name), server) != null) {
                throw new IllegalStateException("app.servers에 대소문자만 다른 서버 이름이 겹친다: " + name);
            }
            if (!environment.containsProperty(WEBHOOK_PREFIX + server.adminChannel())) {
                throw new IllegalStateException("app.servers." + name + ".admin-channel이 가리키는 "
                        + WEBHOOK_PREFIX + server.adminChannel() + " 설정이 없다");
            }
            if (!environment.containsProperty(WEBHOOK_PREFIX + server.requestChannelOrAdmin())) {
                throw new IllegalStateException("app.servers." + name + ".request-channel이 가리키는 "
                        + WEBHOOK_PREFIX + server.requestChannelOrAdmin() + " 설정이 없다");
            }
            if (server.hasExtensionChannel()
                    && !environment.containsProperty(WEBHOOK_PREFIX + server.extensionChannel())) {
                throw new IllegalStateException("app.servers." + name + ".extension-channel이 가리키는 "
                        + WEBHOOK_PREFIX + server.extensionChannel() + " 설정이 없다");
            }
        });
    }

    /**
     * 사용자 안내에 넣을 문의(오류 신고) 폼 주소. 서버에 따로 두지 않았거나 서버를 모르면(null) 기본 폼이다.
     */
    public String inquiryFormUrl(String serverName) {
        return Optional.ofNullable(serverName)
                .flatMap(this::find)
                .map(Server::inquiryFormUrl)
                .filter(url -> !isBlank(url))
                .map(String::trim)
                .orElse(defaultInquiryFormUrl);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public Optional<String> publicHost(String serverName) {
        return find(serverName).map(Server::publicHost);
    }

    /** 새 사용 신청서를 보낼 채널. 서버에 request-channel이 없으면 관리 채널과 같다. */
    public Optional<String> requestWebhookUrl(String serverName) {
        return find(serverName).map(server -> environment.getProperty(WEBHOOK_PREFIX + server.requestChannelOrAdmin()));
    }

    /**
     * 신청서 채널의 Slack 채널 ID. 있으면 신청서를 봇으로 올려 후속 알림을 스레드 댓글로 달 수 있다.
     * 적어 두지 않은 서버는 빈 값이고, 그때는 webhook으로만 보낸다.
     */
    public Optional<String> requestChannelId(String serverName) {
        return find(serverName)
                .map(server -> environment.getProperty(CHANNEL_ID_PREFIX + server.requestChannelOrAdmin()))
                .filter(id -> !id.isBlank());
    }

    /** 사용 기간 연장 요청을 받을 채널의 webhook. 서버에 extension-channel을 두지 않았으면 빈 값이다. */
    public Optional<String> extensionWebhookUrl(String serverName) {
        return find(serverName)
                .filter(Server::hasExtensionChannel)
                .map(server -> environment.getProperty(WEBHOOK_PREFIX + server.extensionChannel()));
    }

    /** 그 채널의 Slack 채널 ID. 적어 두지 않았으면 빈 값이고, 그때는 webhook으로만 보낸다. */
    public Optional<String> extensionChannelId(String serverName) {
        return find(serverName)
                .filter(Server::hasExtensionChannel)
                .map(server -> environment.getProperty(CHANNEL_ID_PREFIX + server.extensionChannel()))
                .filter(id -> !id.isBlank());
    }

    /**
     * 사용자에게 안내할 공인 포트. 포워딩 구성이 없거나 대역 밖이거나 숫자가 아니면 NodePort를 그대로 돌려준다 —
     * 외부에 열리지 않은 포트라는 사실이 그대로 드러나는 편이 틀린 번호를 안내하는 것보다 낫다.
     */
    public String publicPort(String serverName, String nodePort) {
        return find(serverName)
                .map(Server::portForwarding)
                .map(forwarding -> toPublicPort(forwarding, nodePort))
                .orElse(nodePort);
    }

    private static String toPublicPort(PortForwarding forwarding, String nodePort) {
        try {
            int offset = Integer.parseInt(nodePort) - forwarding.nodePortBase();
            if (offset >= 0 && offset < forwarding.size()) {
                return String.valueOf(forwarding.publicPortBase() + offset);
            }
        } catch (NumberFormatException ignored) {
            // 빈 문자열 등 — 원본 그대로 반환
        }
        return nodePort;
    }

    private Optional<Server> find(String serverName) {
        if (serverName == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(servers.get(normalize(serverName)));
    }

    private static String normalize(String name) {
        return name.trim().toUpperCase(Locale.ROOT);
    }
}
