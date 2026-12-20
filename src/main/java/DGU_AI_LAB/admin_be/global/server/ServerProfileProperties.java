package DGU_AI_LAB.admin_be.global.server;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

import java.util.Map;

/**
 * 서버(리소스 그룹의 serverName)마다 다른 운영 정보. 주소·포트 대역·알림 채널은 배포 환경의 사실이라
 * 코드가 아니라 설정({@code app.servers.<serverName>})에 둔다. 서버가 늘면 설정 항목만 추가한다.
 *
 * <pre>
 * app:
 *   servers:
 *     FARM:
 *       public-host: 203.0.113.10
 *       admin-channel: farm-admin      # slack-webhook-url.farm-admin
 *       request-channel: farm-request  # 생략하면 admin-channel. 새 사용 신청서만 따로 받을 채널
 *       port-forwarding:               # 생략하면 NodePort를 그대로 안내
 *         node-port-base: 30000
 *         public-port-base: 9300
 *         size: 80
 *     LAB:
 *       public-host: 203.0.113.10
 *       admin-channel: lab-admin
 *       request-channel: lab-request
 *       extension-channel: lab-inquiry   # 생략하면 request-channel. 사용 기간 연장 요청을 받을 채널
 *       inquiry-form-url: https://forms.gle/lab-form  # 생략하면 app.inquiry-form-url
 *       port-forwarding:
 *         node-port-base: 30130
 *         public-port-base: 9400
 *         size: 2638
 *   inquiry-form-url: https://forms.gle/default-form   # 서버를 모르는 안내(계정·비밀번호 등)와 폼을 따로 두지 않은 서버
 * </pre>
 *
 * <p>사용자 안내 문구의 {@code [[INQUIRY_FORM_URL]]} 자리에는 그 안내가 속한 서버의 문의 폼 주소가 들어간다
 * ({@link DGU_AI_LAB.admin_be.global.util.MessageUtils}). 서버마다 오류 신고 폼이 달라서 문구 양식을 서버별로 나누지 않고 주소만 설정으로 둔다.
 *
 * <p>같은 키 이름으로 {@code slack-channel-id.<키>}에 Slack 채널 ID를 적어 두면(선택) 신청서를 봇으로 올리고, 그 신청의
 * 취소 알림을 신청서 메시지의 스레드 댓글로 단다. 봇이 그 채널에 들어가 있어야 하며, 안 되면 webhook으로 대신 보낸다.
 *
 * <p>admin-channel·request-channel·extension-channel은 webhook 주소가 아니라 {@code slack-webhook-url} 아래 키 이름이다. webhook은 비밀값이라
 * 한곳에 모아 두고, 실험 스택처럼 알림을 막아야 하는 환경이 그 한곳만 덮어쓰면 되게 한다.
 */
@Validated
@ConfigurationProperties(prefix = "app")
public record ServerProfileProperties(@NotEmpty Map<String, @Valid Server> servers, String inquiryFormUrl) {

    @ConstructorBinding
    public ServerProfileProperties {
    }

    public ServerProfileProperties(Map<String, Server> servers) {
        this(servers, null);
    }

    public record Server(@NotBlank String publicHost,
                         @NotBlank String adminChannel,
                         String requestChannel,
                         @Valid PortForwarding portForwarding,
                         String inquiryFormUrl,
                         String extensionChannel) {

        @ConstructorBinding
        public Server {
        }

        public Server(String publicHost, String adminChannel, String requestChannel, PortForwarding portForwarding) {
            this(publicHost, adminChannel, requestChannel, portForwarding, null, null);
        }

        public Server(String publicHost, String adminChannel, String requestChannel, PortForwarding portForwarding,
                      String inquiryFormUrl) {
            this(publicHost, adminChannel, requestChannel, portForwarding, inquiryFormUrl, null);
        }

        /** 새 사용 신청서를 보낼 채널. 따로 두지 않았으면 관리 채널로 보낸다. */
        public String requestChannelOrAdmin() {
            return requestChannel == null || requestChannel.isBlank() ? adminChannel : requestChannel;
        }

        /** 사용 기간 연장 요청을 받을 채널을 따로 두었는지. */
        public boolean hasExtensionChannel() {
            return extensionChannel != null && !extensionChannel.isBlank();
        }
    }

    /**
     * 공인 주소의 [publicPortBase, publicPortBase + size) 대역이 NodePort [nodePortBase, nodePortBase + size)로
     * 같은 오프셋에 포워딩되는 구성.
     */
    public record PortForwarding(@Min(1) int nodePortBase, @Min(1) int publicPortBase, @Min(1) int size) {
    }
}
