package DGU_AI_LAB.admin_be.domain.wiki.controller;

import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments;
import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments.*;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiCommentService;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.common.SuccessResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/wiki/comments")
@RequiredArgsConstructor
public class WikiCommentController {
    private final WikiCommentService service;

    @GetMapping
    public ResponseEntity<SuccessResponse<?>> list(
            @RequestParam @Size(max = 500) @Pattern(regexp = WikiComments.PAGE) String page,
            @AuthenticationPrincipal CustomUserDetails actor) {
        return SuccessResponse.ok(service.list(page, actor));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<?>> create(@Valid @RequestBody Create request,
                                                      @AuthenticationPrincipal CustomUserDetails actor) {
        return SuccessResponse.created(service.create(request, actor));
    }

    @PostMapping("/{id}/replies")
    public ResponseEntity<SuccessResponse<?>> reply(@PathVariable Long id, @Valid @RequestBody Reply request,
                                                     @AuthenticationPrincipal CustomUserDetails actor) {
        return SuccessResponse.created(service.reply(id, request, actor));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<Void> edit(@PathVariable Long id, @Valid @RequestBody Edit request,
                                      @AuthenticationPrincipal CustomUserDetails actor) {
        service.edit(id, request, actor);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, @RequestParam @PositiveOrZero long version,
                                        @AuthenticationPrincipal CustomUserDetails actor) {
        service.delete(id, version, actor);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/resolution")
    public ResponseEntity<Void> resolve(@PathVariable Long id, @Valid @RequestBody Resolution request,
                                         @AuthenticationPrincipal CustomUserDetails actor) {
        service.resolve(id, request, actor);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/anchor")
    public ResponseEntity<Void> reattach(@PathVariable Long id, @Valid @RequestBody Reattach request,
                                          @AuthenticationPrincipal CustomUserDetails actor) {
        service.reattach(id, request, actor);
        return ResponseEntity.noContent().build();
    }
}
