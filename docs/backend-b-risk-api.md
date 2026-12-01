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
