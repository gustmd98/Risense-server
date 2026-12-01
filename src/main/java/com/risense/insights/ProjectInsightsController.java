package com.risense.insights;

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
@Tag(name="프로젝트 현황",description="위험 종합 점수 없이 작업 현황·현재 업무 배정을 조회합니다.")
@SecurityRequirement(name="bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode="401",description="로그인 필요",content=@Content(schema=@Schema(implementation=ApiError.class))),
    @ApiResponse(responseCode="403",description="PROJECT_ACCESS_DENIED",content=@Content(schema=@Schema(implementation=ApiError.class))),
    @ApiResponse(responseCode="404",description="PROJECT_NOT_FOUND",content=@Content(schema=@Schema(implementation=ApiError.class)))
})
public class ProjectInsightsController {
    private final ProjectInsightsService service;
    public ProjectInsightsController(ProjectInsightsService service){this.service=service;}
    @GetMapping("/overview")
    @Operation(summary="프로젝트 작업 현황 요약",description="승인된 팀원 전용. 지연·이슈·미배정은 중복될 수 있습니다. 종료 시각 기준이며 프로젝트 종합 점수는 제공하지 않습니다.")
    @ApiResponse(responseCode="200",description="성공",content=@Content(mediaType="application/json",schema=@Schema(implementation=InsightsData.Overview.class)))
    public InsightsData.Overview overview(@PathVariable long projectId,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return service.overview(projectId,Long.parseLong(jwt.getSubject()));}
    @GetMapping("/workload")
    @Operation(summary="팀원별 현재 업무 배정량",description="미완료·미취소 작업 S2/M4/L8/XL16을 승인된 공동 담당자에게 균등 분배합니다. 미배정량도 비율 분모에 포함합니다. 실제 기여도가 아니며 0분모 비율은 null입니다.")
    @ApiResponse(responseCode="200",description="성공",content=@Content(mediaType="application/json",schema=@Schema(implementation=InsightsData.Workload.class)))
    public InsightsData.Workload workload(@PathVariable long projectId,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return service.workload(projectId,Long.parseLong(jwt.getSubject()));}

}
