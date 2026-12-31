package DGU_AI_LAB.admin_be.domain.wiki.controller;

import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiEditor;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiLiveUpdates;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

@RestController
@RequestMapping("/api/admin/wiki")
@RequiredArgsConstructor
public class WikiDocumentController {
    private final WikiEditor editor;
    private final WikiLiveUpdates live;

    @GetMapping("/live")
    public DeferredResult<WikiLiveUpdates.Version> watch(
            @RequestParam @Size(max = 500) @Pattern(regexp = WikiComments.PAGE) String page,
            @RequestParam(defaultValue = "") @Size(max = 64) String since) {
        return live.watch(page, since);
    }

    @GetMapping("/document")
    public ResponseEntity<WikiEditor.Document> read(
            @RequestParam @Size(max = 500) @Pattern(regexp = WikiComments.PAGE) String page,
            @RequestParam(required = false) @Pattern(regexp = "[0-9a-f]{40}") String base,
            @RequestParam(required = false) @Pattern(regexp = "[0-9a-f]{40}") String version) {
        return editor.read(page, base, version);
    }

    @PostMapping("/document/preview")
    public ResponseEntity<WikiEditor.Document> preview(@Valid @RequestBody WikiEditor.Change change) {
        return editor.preview(change);
    }

    @PutMapping("/document")
    public ResponseEntity<WikiEditor.Document> save(@Valid @RequestBody WikiEditor.Change change,
                                                    @AuthenticationPrincipal CustomUserDetails actor) {
        return editor.save(change, actor);
    }
}
