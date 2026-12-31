package DGU_AI_LAB.admin_be.domain.wiki.controller;

import DGU_AI_LAB.admin_be.domain.wiki.service.WikiGitHubService;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.common.SuccessResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/admin/wiki/github")
@RequiredArgsConstructor
public class WikiGitHubController {
    private final WikiGitHubService service;

    @GetMapping
    public ResponseEntity<SuccessResponse<?>> status(@AuthenticationPrincipal CustomUserDetails actor) {
        return SuccessResponse.ok(service.status(actor.getUserId()));
    }

    @PostMapping("/attempts")
    public ResponseEntity<SuccessResponse<?>> start(@AuthenticationPrincipal CustomUserDetails actor) {
        return SuccessResponse.created(service.start(actor.getUserId()));
    }

    @PostMapping("/attempts/{attempt}/poll")
    public ResponseEntity<SuccessResponse<?>> poll(@AuthenticationPrincipal CustomUserDetails actor,
                                                   @PathVariable UUID attempt) {
        return SuccessResponse.ok(service.poll(actor.getUserId(), attempt));
    }

    @PostMapping("/attempts/{attempt}/confirm")
    public ResponseEntity<SuccessResponse<?>> confirm(@AuthenticationPrincipal CustomUserDetails actor,
                                                      @PathVariable UUID attempt) {
        return SuccessResponse.ok(service.confirm(actor.getUserId(), attempt));
    }

    @DeleteMapping("/attempts/{attempt}")
    public ResponseEntity<Void> cancel(@AuthenticationPrincipal CustomUserDetails actor, @PathVariable UUID attempt) {
        service.cancel(actor.getUserId(), attempt);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> unlink(@AuthenticationPrincipal CustomUserDetails actor) {
        service.unlink(actor.getUserId());
        return ResponseEntity.noContent().build();
    }
}
