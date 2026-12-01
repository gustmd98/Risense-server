package com.risense.checkin;

import com.risense.api.error.ApiError;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}")
@Tag(name="체크인 분석")
@SecurityRequirement(name="bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode="400",description="INVALID_REQUEST",content=@Content(schema=@Schema(implementation=ApiError.class))),
    @ApiResponse(responseCode="401",description="로그인 필요",content=@Content(schema=@Schema(implementation=ApiError.class))),
    @ApiResponse(responseCode="403",description="PROJECT_ACCESS_DENIED",content=@Content(schema=@Schema(implementation=ApiError.class))),
    @ApiResponse(responseCode="404",description="PROJECT_NOT_FOUND / TASK_NOT_FOUND",content=@Content(schema=@Schema(implementation=ApiError.class)))
})
public class CheckinAnalyticsController {
    private final CheckinAnalyticsService service;
    public CheckinAnalyticsController(CheckinAnalyticsService service){this.service=service;}
    @GetMapping("/checkins/recent")
    @Operation(summary="최근 팀 체크인과 연속 누락",description="limit 기본3, 1~10. 현재 대기 회차 포함. 연속 누락은 표시 개수와 독립적으로 종료된 유효 회차만 계산하고 제외·대기는 건너뜁니다.")
    @ApiResponse(responseCode="200",description="성공",content=@Content(mediaType="application/json",schema=@Schema(implementation=CheckinAnalyticsData.Recent.class)))
    public CheckinAnalyticsData.Recent recent(@PathVariable long projectId,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="3")int limit){return service.recent(projectId,Long.parseLong(jwt.getSubject()),limit);}
    @GetMapping("/tasks/{taskId}/checkins")
    @Operation(summary="작업별 체크인 제출 기록",description="승인된 팀원 전용. limit 기본20, 1~100. 회차 단위 커서로 같은 회차의 모든 제출자를 함께 반환합니다. 과거 스냅샷을 현재 작업 정보로 대체하지 않습니다.")
    @ApiResponse(responseCode="200",description="성공",content=@Content(mediaType="application/json",schema=@Schema(implementation=CheckinAnalyticsData.TaskHistoryPage.class)))
    public CheckinAnalyticsData.TaskHistoryPage taskHistory(@PathVariable long projectId,@PathVariable long taskId,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt,@RequestParam(required=false)Long beforeRoundId,@RequestParam(defaultValue="20")int limit){return service.taskHistory(projectId,taskId,Long.parseLong(jwt.getSubject()),beforeRoundId,limit);}

}
