package DGU_AI_LAB.admin_be.domain.wiki.controller;

import DGU_AI_LAB.admin_be.domain.wiki.service.WikiGitHubService;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.common.SuccessResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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

    public record Gist(@NotBlank @Size(max = 512) String url) {}

    @PostMapping("/attempts/{attempt}/verify")
    public ResponseEntity<SuccessResponse<?>> verify(@AuthenticationPrincipal CustomUserDetails actor,
                                                     @PathVariable UUID attempt, @Valid @RequestBody Gist gist) {
        return SuccessResponse.ok(service.verify(actor.getUserId(), attempt, gist.url()));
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
