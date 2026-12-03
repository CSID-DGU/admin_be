package DGU_AI_LAB.admin_be.global.util;

import DGU_AI_LAB.admin_be.global.server.ServerProfileRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 문구 양식(DB message_templates → messages.properties)에 값을 채운다.
 *
 * <p>양식의 {@value #INQUIRY_FORM_TOKEN} 자리에는 문의(오류 신고) 폼 주소가 들어간다. 폼은 서버(FARM/LAB)마다 달라서
 * 서버가 정해진 안내는 {@link #getFor}로 그 서버의 폼을, 계정·비밀번호처럼 서버가 없는 안내는 {@link #get}으로 기본 폼을 넣는다.
 * MessageFormat의 {@code {n}} 자리가 아니라 별도 표시를 쓰는 이유는 관리자가 DB에 고쳐 둔 양식의 번호 자리를 건드리지 않기 위해서다.
 */
@Component
@RequiredArgsConstructor
public class MessageUtils {

    public static final String INQUIRY_FORM_TOKEN = "[[INQUIRY_FORM_URL]]";
    static final String FALLBACK_INQUIRY_FORM_URL = "https://forms.gle/nACaxj2UeJF56V2i7";

    private final MessageSource messageSource;
    private ServerProfileRegistry serverProfiles;

    /** 서버 설정이 없는 단위 시험에서는 비워 두고, 그때는 기존 문의 폼을 넣는다. */
    @Autowired(required = false)
    public void setServerProfiles(ServerProfileRegistry serverProfiles) {
        this.serverProfiles = serverProfiles;
    }

    public String get(String code, Object... args) {
        return getFor(null, code, args);
    }

    /** serverName의 문의 폼을 넣는다. 모르는 서버나 null이면 기본 폼이다. */
    public String getFor(String serverName, String code, Object... args) {
        String text = messageSource.getMessage(code, args, Locale.KOREA);
        if (text == null || !text.contains(INQUIRY_FORM_TOKEN)) {
            return text;
        }
        String url = serverProfiles == null ? FALLBACK_INQUIRY_FORM_URL : serverProfiles.inquiryFormUrl(serverName);
        return text.replace(INQUIRY_FORM_TOKEN, url);
    }
}
