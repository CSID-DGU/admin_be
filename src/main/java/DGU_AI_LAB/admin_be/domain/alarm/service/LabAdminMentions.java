package DGU_AI_LAB.admin_be.domain.alarm.service;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * LAB에서 승인이 필요한 접수 알림에 LAB 관리자를 태그한다. 보내는 시점에 등급이 LAB_ADMIN인 활성 사용자 전원이 대상이다.
 * 태그는 부가 정보라, 찾지 못하거나 조회가 실패하면 그 사람(또는 전원)을 빼고 알림은 그대로 보낸다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LabAdminMentions {

    private static final String LAB = "LAB";

    private final UserRepository userRepository;
    private final SlackApiService slackApiService;

    /** 제목(첫 덩어리) 바로 아래에 태그 줄을 넣는다. LAB 알림이 아니거나 태그할 사람이 없으면 글을 그대로 돌려준다. */
    public String addTo(String message, String serverName) {
        if (!LAB.equalsIgnoreCase(serverName)) {
            return message;
        }
        List<String> mentions = mentions();
        if (mentions.isEmpty()) {
            return message;
        }
        String line = String.join(", ", mentions) + " 님 확인 부탁드립니다.";
        String[] titleAndBody = message.split("\\n[ \\t]*\\n", 2);
        return titleAndBody.length == 2
                ? titleAndBody[0] + "\n\n" + line + "\n\n" + titleAndBody[1]
                : message + "\n\n" + line;
    }

    private List<String> mentions() {
        List<String> mentions = new ArrayList<>();
        try {
            for (User admin : userRepository.findAllByRoleAndIsActiveTrueOrderByUserId(Role.LAB_ADMIN)) {
                Optional<String> slackId = slackApiService.findUserId(admin.getName(), admin.knownEmails());
                slackId.ifPresentOrElse(
                        id -> mentions.add("<@" + id + ">"),
                        () -> log.warn("LAB 관리자를 Slack에서 찾지 못해 태그에서 뺀다: userId={}", admin.getUserId()));
            }
        } catch (Exception e) {
            log.warn("LAB 관리자 조회 실패 - 찾은 사람만 태그한다", e);
        }
        return mentions;
    }
}
