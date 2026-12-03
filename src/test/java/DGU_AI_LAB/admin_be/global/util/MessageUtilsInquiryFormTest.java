package DGU_AI_LAB.admin_be.global.util;

import DGU_AI_LAB.admin_be.global.server.ServerProfileProperties;
import DGU_AI_LAB.admin_be.global.server.ServerProfileProperties.Server;
import DGU_AI_LAB.admin_be.global.server.ServerProfileRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MessageUtilsInquiryFormTest {

    private static final String FARM_FORM = "https://forms.gle/farm";
    private static final String LAB_FORM = "https://forms.gle/oh6wP3m7e71MAu5m8";

    private static ServerProfileRegistry registry(String defaultForm) {
        MockEnvironment env = new MockEnvironment()
                .withProperty("slack-webhook-url.farm-admin", "https://hooks.example/farm")
                .withProperty("slack-webhook-url.lab-admin", "https://hooks.example/lab");
        Map<String, Server> servers = Map.of(
                "FARM", new Server("farm.example.org", "farm-admin", null, null, null),
                "LAB", new Server("lab.example.org", "lab-admin", null, null, LAB_FORM));
        return new ServerProfileRegistry(new ServerProfileProperties(servers, defaultForm), env);
    }

    private static MessageUtils utils(ServerProfileRegistry registry) {
        StaticMessageSource source = new StaticMessageSource();
        source.addMessage("t", Locale.KOREA, "{0}님 - 문의 폼: " + MessageUtils.INQUIRY_FORM_TOKEN);
        MessageUtils utils = new MessageUtils(source);
        if (registry != null) {
            utils.setServerProfiles(registry);
        }
        return utils;
    }

    @Test
    void 서버마다_자기_문의_폼이_들어간다() {
        MessageUtils utils = utils(registry(FARM_FORM));
        assertThat(utils.getFor("LAB", "t", "가")).isEqualTo("가님 - 문의 폼: " + LAB_FORM);
        assertThat(utils.getFor("lab", "t", "가")).endsWith(LAB_FORM);
        // 서버에 폼을 따로 두지 않았으면 기본 폼이다.
        assertThat(utils.getFor("FARM", "t", "가")).endsWith(FARM_FORM);
    }

    @Test
    void 서버를_모르면_기본_폼이고_설정이_없으면_기존_폼이다() {
        assertThat(utils(registry(FARM_FORM)).get("t", "가")).endsWith(FARM_FORM);
        assertThat(utils(registry(FARM_FORM)).getFor("UNKNOWN", "t", "가")).endsWith(FARM_FORM);
        assertThat(utils(registry(null)).get("t", "가")).endsWith("https://forms.gle/nACaxj2UeJF56V2i7");
        assertThat(utils(null).getFor("LAB", "t", "가")).endsWith("https://forms.gle/nACaxj2UeJF56V2i7");
    }

    @Test
    void 실제_양식에_자리표시가_남지_않는다() {
        ResourceBundleMessageSource bundle = new ResourceBundleMessageSource();
        bundle.setBasename("messages");
        bundle.setDefaultEncoding("UTF-8");
        MessageUtils utils = new MessageUtils(bundle);
        utils.setServerProfiles(registry(FARM_FORM));
        Object[] args = {"이름", "서버", "계정", "a", "b", "c", "d", "e"};
        String lab = utils.getFor("LAB", "email.container.created.body", args);
        assertThat(lab).contains(LAB_FORM).doesNotContain(MessageUtils.INQUIRY_FORM_TOKEN).doesNotContain(FARM_FORM);
        assertThat(utils.getFor("FARM", "email.container.created.body", args)).contains(FARM_FORM);
        assertThat(utils.get("email.password-changed.body", args)).doesNotContain(MessageUtils.INQUIRY_FORM_TOKEN);
    }
}
