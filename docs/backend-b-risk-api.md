# 작업 위험 점수 API

기존 작업 목록·상세·생성/수정/담당변경/일정변경/취소 응답에 같은 평가 결과를 제공한다.

- `riskScore`: 0~100 정수값의 number. 점수는 `max(0, 기대 진행률 - 실제 진행률)`의 최종 반올림값.
- 기대 진행률: 한국 시간 시작일 00시부터 마감일 다음 날 00시까지 경과 비율, 0~100 제한.
- 실제 진행률: 실제 완료 하위 작업 수/전체 하위 작업 수. 기존 progress 정수 표시 필드는 유지.
- 등급: SAFE 0~24, WATCH 25~49, CAUTION 50~69, DANGER 70~84, CRITICAL 85~100.
- 완료는 0/COMPLETED, 취소는 null/EXCLUDED, 날짜 누락·역전은 null/INSUFFICIENT_DATA.
- `riskReasons`: SCHEDULE_SHORTFALL의 기대/실제/부족 비율과 별도의 OPEN_ISSUE 정보. 이슈는 점수에 가산하지 않는다.
- `riskDataWarnings`: NO_SUBTASKS, MISSING_START_DATE, MISSING_DUE_DATE, INVALID_TASK_DATES.
- `hasOpenIssue`: 열린 이슈 또는 BLOCKED. 완료 후에도 남은 열린 이슈를 표시할 수 있다.
- `riskAsOf`: 평가 기준 시각. 종료 시각이 있으면 고정. `riskCalculatedAt`: 실제 응답 계산 시각.
- `riskRuleVersion`: task-risk-v1.

첫 체크인을 기다리지 않으며 매 조회에 현재 저장된 일정과 진행 상태를 반영한다. 확정 계획·버전·계획 기준 진단을 조회하거나 변경하지 않는다. 점수 0은 이 산식의 진행 부족이 없다는 뜻이며 이슈 해소·품질을 보장하지 않는다. 예를 들어 마감 초과+90% 완료는 10점이며 overdue=true이다. 날짜 없는 작업을 0점으로 대체하지 않는다.

프로젝트 전체 점수·진단 신뢰도·증감/추이는 제공하지 않는다. 프론트는 서버 riskScore/riskLevel을 표시하고 null이면 계산 사유를 안내한다. 과거 체크인에 현재 위험 점수를 소급 저장하지 않는다.

## 프로젝트 작업 현황

`GET /api/projects/{projectId}/overview`: 승인된 멤버에게 totalTasks(취소 제외), completedTasks, overdueTasks, openIssueTasks, unassignedTasks(미완료·미취소의 유효 담당자 없음), cancelledTasks, riskUnassessableTasks와 asOf/calculatedAt을 반환한다. 완료 작업에 남은 이슈도 집계한다. 항목끼리 겹칠 수 있으며 합계를 전체 작업 수로 해석하지 않는다. 빈 프로젝트는 건수 0이다. 종료 시각을 기준으로 지연을 판정한다.

## 현재 업무 배정 비중

`GET /api/projects/{projectId}/workload`: 미완료·미취소 작업의 size를 S2/M4/L8/XL16 상대 단위로 계산한다. 승인된 공동 담당자에게 균등 분배하며 미배정량도 전체 분모에 포함한다. totalWorkload/unassignedWorkload/unassignedSharePercent, 팀원별 assignedTaskCount/assignedWorkload/sharePercent 및 asOf/calculatedAt을 반환한다. 공동 작업 건수는 멤버별 중복될 수 있다. 배정 0인 승인 멤버도 포함하며 0분모 비율은 null이다. 최종 표시만 소수 둘째 자리 반올림하므로 표시 합계에 미세한 오차가 있을 수 있다. 업무 분할·비중 보존 정책, 개인 실제 기여도나 과다 업무 라벨은 변경·추정하지 않는다.

## 최근 체크인·연속 누락

`GET /api/projects/{projectId}/checkins/recent?limit=3` (1~10): 현재까지 열린 회차의 rounds(기존 Status 형태), members(memberId/nickname/departed/consecutiveMissedCount), asOf/calculatedAt. 대상 0인 회차도 표시하며 비율은 null이다. 연속 누락은 표시 limit와 독립적이며 제출 종료된 유효 대상 회차만 본다. 대기·제외는 건너뛰고 정시/지각 제출에서 끊는다. 종료 프로젝트는 closedAt 기준이다.

## 작업별 제출 이력·이전 개인 보고

`GET /api/projects/{projectId}/tasks/{taskId}/checkins?limit=20&beforeRoundId=...` (limit 1~100, 커서 양수): items는 round와 그 회차의 submissions 전체를 포함한다. 각 제출에는 memberId/nickname, late/submittedAt/updatedAt/revision, 해당 task 스냅샷이 있다. nextBeforeRoundId로 다음 회차 페이지를 요청한다. 같은 회차의 제출자를 중간에 자르지 않는다. 완료·취소·담당 해제 후에도 기존 사본을 보존하며 현재 승인된 프로젝트 멤버가 조회할 수 있다.

현재 체크인 대상에는 본인의 해당 작업 직전 제출에서 requestToTeam/nextAction만 기본값으로 제시한다. 직전 값이 빈 문자열/null이면 그대로 유지한다. 현재 회차 제출이 있다면 그것을 우선 표시한다. 공동 작업의 상태·진행률·이슈·산출물은 현재 값이며 다른 사람의 개인 보고는 복사하지 않는다. 개인 기본값은 shared-state version hash에 포함하지 않아 정상 제출의 충돌 검사 의미를 유지한다.

## 제출 당시 확정 계획 정보

`GET /api/projects/{projectId}/checkins/recent`의 `rounds[].members[].submission.plan`과
`GET /api/projects/{projectId}/tasks/{taskId}/checkins`의 `items[].submissions[].plan`은
저장된 제출 당시의 계획 문맥(version, hasUnconfirmedChanges, diagnosedAt, alerts)을 반환한다.
재확정 후에도 과거 제출에는 당시 버전·주의를 유지하며, 현재 계획으로 재계산하지 않는다.
계획 문맥 저장 전의 과거 제출은 plan=null이다. 현재 체크인의 최상위 plan은 현재 진단이고,
submission.plan은 제출 당시 진단이므로 서로 다른 버전일 수 있다.
