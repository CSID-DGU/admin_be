package DGU_AI_LAB.admin_be.domain.wiki.controller.docs;

import DGU_AI_LAB.admin_be.error.dto.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;

@Tag(name = "3. 관리자 위키", description = "관리자 위키(/wiki/) 열람 확인 API")
public interface WikiSessionApi {

    @Operation(summary = "위키 열람 시작", description = "관리자에게 위키에서만 통하는 쿠키를 8시간짜리로 줍니다. 이 쿠키로는 다른 API를 부를 수 없습니다.")
    @ApiResponse(responseCode = "204", description = "쿠키 발급")
    @ApiResponse(responseCode = "403", description = "관리자가 아님",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    ResponseEntity<Void> open(@Parameter(hidden = true) Long userId);

    @Operation(summary = "위키 열람 확인", description = "프론트엔드 nginx가 위키 요청마다 부릅니다. 쿠키가 유효하고 지금도 관리자인지 확인합니다.")
    @ApiResponse(responseCode = "204", description = "열람 가능")
    @ApiResponse(responseCode = "401", description = "쿠키가 없거나 만료·변조됨, 또는 비활성화된 계정",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "403", description = "관리자가 아님",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    ResponseEntity<Void> check(@Parameter(hidden = true) String wikiToken);

    @Operation(summary = "위키 열람 종료", description = "위키 쿠키를 지웁니다. 로그아웃할 때 부르며, 로그인이 이미 끝났어도 됩니다.")
    @ApiResponse(responseCode = "204", description = "쿠키 삭제")
    ResponseEntity<Void> close();
}
