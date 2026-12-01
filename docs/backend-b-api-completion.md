# B API 보완 및 배포 확인

## 추가·보완 API

- 기존 GET /api/projects/{projectId}/tasks 및 /tasks/{taskId}: 실제 riskScore, 등급·평가 상태·근거·데이터 부족·기준 시각. 생성/수정/일정/담당/취소 응답도 동일 평가.
- GET /api/projects/{projectId}/overview: 지연·미해결 이슈·미배정 등 현황. 프로젝트 전체 점수 없음.
- GET /api/projects/{projectId}/workload: 현재 작업의 공동 배정량·미배정 비중. 실제 기여도 아님.
- GET /api/projects/{projectId}/checkins/recent: 최근 회차와 전체 종료 회차 기준 연속 누락.
- GET /api/projects/{projectId}/tasks/{taskId}/checkins: 회차 단위 페이지의 작업별 과거 사본.
- 기존 GET /checkins/current: 직전 본인 개인 보고 기본값. 공동 정보와 충돌 hash는 현재 기준 유지.

상세 계약은 backend-b-risk-api.md 참조. 계획 확정·재확정·버전·기준 계획 주의·리포트 계획 비교 기능과 프론트는 수정하지 않았다. DB 마이그레이션 추가 없음.

## 검증

Java 21 / PostgreSQL 16 별도 로컬 테스트 DB에서 CHECKIN_TEST_DB, BOARD_TEST_DB, B_API_TEST_DB를 disposable로 지정하여 clean test bootJar 실행. 전체 206개 테스트 성공, 실패·오류·생략 0.

날짜·정수 등급 경계·0분모·종료 기준, 실제 DB 하위 작업 집계, 목록/상세/수정 응답 일치, 공동 배정·탈퇴자·빈 프로젝트, 최근 회차·긴 누락·제외·지각, 회차 페이지의 복수 제출자, 이전 빈 개인 값, 과거 스냅샷 보존, 신규 경로 HTTP 인증·권한·입력 검증을 포함한다.

운영 서버에서는 테스트 데이터를 생성하지 않고 배포 후 health/Swagger 및 기존 시연 데이터 조회만 확인한다. CI는 환경 변수 없는 기본 테스트를 수행하므로 DB 통합 테스트는 위 로컬 별도 DB에서 별도로 검증했다.

독립 리뷰에서 발견한 동일 회차 개인 입력 우선순위, 정확한 점수·배정 비율 반올림, 템플릿 자정 기준 시각은 회귀 테스트 RED→GREEN 후 수정했다. 최종 JAR에서 실제 HTTP 45개 요청(회원가입·로그인·작업·하위 작업·이슈·체크인 제출·사본·신규 집계·401/403/400·Swagger)을 통과했고 API 경로는 42개에서 46개가 되었다.

후속 최적화: 개인 기본값 조회는 기존 과거 JSON 사본에서 읽으므로 이력이 매우 많은 프로젝트에서는 조회 투영·제출 검증 시 조회 생략을 추가 최적화할 수 있다. 기능·권한·사본 보존 검증은 통과했다.
