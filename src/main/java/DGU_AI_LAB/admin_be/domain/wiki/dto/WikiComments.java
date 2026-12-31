package DGU_AI_LAB.admin_be.domain.wiki.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

public final class WikiComments {
    private WikiComments() {}

    // MkDocs page.file.src_uri (URL, 쿼리 문자열, #절 이름은 포함하지 않는다).
    public static final String PAGE = "^(?!.*(?:^|/)\\.{1,2}(?:/|$))[^/\\\\?#\\p{Cc}]+(?:/[^/\\\\?#\\p{Cc}]+)*\\.md$";

    public record Anchor(
            @NotBlank @Size(max = 1500) String quote,
            @NotNull @Size(max = 64) String before,
            @NotNull @Size(max = 64) String after,
            @NotNull @Positive Integer count) {}

    public record Create(
            @NotBlank @Size(max = 500) @Pattern(regexp = PAGE) String page,
            @NotNull @Valid Anchor anchor,
            @NotBlank @Size(max = 3000) String content) {}

    public record Reply(@NotBlank @Size(max = 3000) String content) {}

    public record Edit(@NotBlank @Size(max = 3000) String content, @NotNull @PositiveOrZero Long version) {}

    public record Resolution(@NotNull Boolean resolved, @NotNull @PositiveOrZero Long version) {}

    public record Reattach(@NotNull @Valid Anchor anchor, @NotNull @PositiveOrZero Long version) {}

    public record Item(Long id, Long parentId, String authorName, boolean mine,
                       String content, LocalDateTime createdAt, LocalDateTime editedAt,
                       Anchor anchor, String resolvedBy, long version) {}

    public record Page(String viewerName, List<Item> comments) {}
}
