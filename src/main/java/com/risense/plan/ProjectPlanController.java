package com.risense.plan;

import static com.risense.plan.PlanData.*;
import com.risense.api.error.ApiError;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/projects/{projectId}")
@Tag(name="계획 점검·확정·진단")
@SecurityRequirement(name="bearerAuth")
@ApiResponses({
 @ApiResponse(responseCode="400",description="INVALID_REQUEST / INVALID_PLAN_REASON",content=@Content(schema=@Schema(implementation=ApiError.class))),
 @ApiResponse(responseCode="401",description="로그인 필요",content=@Content(schema=@Schema(implementation=ApiError.class))),
 @ApiResponse(responseCode="403",description="PROJECT_ACCESS_DENIED / PROJECT_MANAGER_REQUIRED",content=@Content(schema=@Schema(implementation=ApiError.class))),
 @ApiResponse(responseCode="404",description="PROJECT_NOT_FOUND / PLAN_NOT_FOUND",content=@Content(schema=@Schema(implementation=ApiError.class))),
 @ApiResponse(responseCode="409",description="PROJECT_NOT_WRITABLE / PLAN_VERSION_CONFLICT / PLAN_HAS_ERRORS / PLAN_WARNINGS_NOT_ACKNOWLEDGED / PLAN_UNCHANGED",content=@Content(schema=@Schema(implementation=ApiError.class)))
})
public class ProjectPlanController {
 private final ProjectPlanService plans;
 public ProjectPlanController(ProjectPlanService plans){this.plans=plans;}
 @GetMapping("/plan") @Operation(summary="계획 작성·확정 상태",description="DRAFT / CONFIRMED / CHANGES_PENDING. 현재 작업은 편집용이며 최신 확정 스냅샷과 별도로 비교합니다.")
 @ApiResponse(responseCode="200",description="계획 상태와 현재 변경 내역",content=@Content(mediaType="application/json",schema=@Schema(implementation=Status.class)))
 public Status status(@PathVariable("projectId") long id,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return plans.status(id,user(jwt));}
 @GetMapping("/plan/check") @Operation(summary="계획 사전 점검",description="errors는 확정 차단, warnings는 확인 후 확정 가능. draftHash와 latestVersion을 확정 요청에 사용합니다.")
 @ApiResponse(responseCode="200",description="오류·경고 및 점검 토큰",content=@Content(mediaType="application/json",schema=@Schema(implementation=Check.class)))
 public Check check(@PathVariable("projectId") long id,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return plans.check(id,user(jwt));}
 @PostMapping("/plan/confirm") @ResponseStatus(HttpStatus.CREATED)
 @Operation(summary="계획 확정·재확정",description="팀장·공동 팀장 전용. 최신 점검 해시·버전과 모든 경고 ID를 전송. 재확정 사유 필수. 같은 계획 재확정 불가. 기존 체크인 회차·대상은 변경하지 않습니다.")
 @ApiResponse(responseCode="201",description="보존된 확정 계획",content=@Content(mediaType="application/json",schema=@Schema(implementation=Version.class)))
 public Version confirm(@PathVariable("projectId") long id,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Confirm request){return plans.confirm(id,user(jwt),request);}
 @GetMapping("/plans") @Operation(summary="확정 계획 버전 목록",description="최신 버전부터 반환합니다.")
 @ApiResponse(responseCode="200",description="버전 목록",content=@Content(mediaType="application/json",array=@ArraySchema(schema=@Schema(implementation=VersionSummary.class))))
 public List<VersionSummary> history(@PathVariable("projectId") long id,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return plans.history(id,user(jwt));}
 @GetMapping("/plans/{version}") @Operation(summary="확정 계획 상세",description="종료 후에도 조회 가능합니다.")
 @ApiResponse(responseCode="200",description="해당 버전의 확정 당시 정보",content=@Content(mediaType="application/json",schema=@Schema(implementation=Version.class)))
 public Version detail(@PathVariable("projectId") long id,@PathVariable("version") int version,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return plans.detail(id,version,user(jwt));}
 @GetMapping("/plans/{version}/changes") @Operation(summary="확정 계획 간 변경 내역",description="compareTo 생략 시 직전 버전. 0은 확정 전 빈 계획입니다.")
 @ApiResponse(responseCode="200",description="추가·수정·제거 및 프로젝트 변경 필드",content=@Content(mediaType="application/json",schema=@Schema(implementation=Changes.class)))
 public Changes changes(@PathVariable("projectId") long id,@PathVariable("version") int version,@RequestParam(name="compareTo",required=false) Integer compareTo,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return plans.changes(id,version,compareTo==null?version-1:compareTo,user(jwt));}
 @GetMapping("/plan/diagnostics") @Operation(summary="확정 계획 대비 진행 진단",description="현재 일정을 바꿔도 재확정 전까지 이전 확정 기준을 사용합니다. 실제 착수 기록을 추정하지 않습니다.")
 @ApiResponse(responseCode="200",description="현재 주의와 최신 확정 버전",content=@Content(mediaType="application/json",schema=@Schema(implementation=Context.class)))
 public Context diagnostics(@PathVariable("projectId") long id,@Parameter(hidden=true) @AuthenticationPrincipal Jwt jwt){return plans.context(id,user(jwt));}
 private long user(Jwt jwt){return Long.parseLong(jwt.getSubject());}
}
