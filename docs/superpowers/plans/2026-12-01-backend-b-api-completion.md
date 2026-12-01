# 백엔드 B API 보완 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 작업 위험·현황·배정량·체크인 조회 API를 완성하고 PR 검증·머지·Oracle 배포까지 수행한다.
**Architecture:** 기존 작업 응답에 읽기 전용 평가기를 연결하고, 새 집계는 독립 패키지·컨트롤러로 추가한다. 날짜·기준 시각·배정량 분모는 공통 구현을 사용한다.
**Tech Stack:** Java 21, Spring Boot 4, JdbcTemplate/JPA, PostgreSQL, JUnit/MockMvc.
**Spec:** ../specs/2026-12-01-backend-b-api-completion-design.md (2026-12-01 사용자 승인)

## Global Constraints

- 다른 팀원 feat/project-plan-lifecycle의 계획·버전·진단 코드는 수정하지 않는다.
- riskScore=max(0, expected-actual), 마지막 정수 반올림; 한국 시간 시작일00시~마감 다음날00시.
- 프로젝트 종합 위험 점수·신뢰도·추이·개인 기여도는 제외한다.
- 기존 공개 필드·권한·대상 정책 유지. 운영 쓰기 시나리오 검증은 하지 않는다.
- 사용자 최신 승인으로 설계안의 배포 제외 문구를 대체한다: 검증 후 PR 머지 및 Oracle 배포 수행.

## Review Focus

- 날짜 누락·당일 일정·한국 자정·종료 시각: 위험 단위·DB 테스트로 검증.
- 공동 배정·미배정·0분모: workload DB 테스트로 합계 검증.
- pending/excluded/late와 긴 누락: recent DB 테스트로 표시 페이지와 독립 검증.
- 같은 회차 여러 제출자·과거 사본·직전 빈 입력: history/default DB 테스트로 검증.
- 미승인·외부 프로젝트·잘못된 커서·응답 경로별 일치: HTTP/DB 테스트로 검증.

### Task 1: 작업 위험 응답
**Files:** risk/TaskRisk.java, risk/TaskRiskReader.java, taskapi/TaskResponse.java, taskapi/TaskService.java, risk/TaskRiskTest.java, bapi/BApiDatabaseTest.java, docs/backend-b-risk-api.md.
**Interfaces:** TaskRisk.evaluate(status,start,due,total,completed,open,asOf,calculatedAt)->Assessment; TaskRiskReader.read(projectId,ids)->Map<Long,Facts>.
- [ ] RED: risk 경계/날짜/분모/완료·취소 단위 테스트 작성·실행.
- [ ] GREEN: 순수 평가기와 묶음 조회, 기존 모든 작업 응답 생성 경로에 연결.
- [ ] Verify: ./gradlew test --tests '*TaskRiskTest' --tests '*TaskServiceTest'; PostgreSQL BApiDatabaseTest 위험 사례.
- [ ] Swagger 예시·위험 산식 문서 작성 후 feat: 작업 위험 점수와 원인 조회 보완 커밋.

### Task 2: 현황 API
**Files:** insights/ProjectInsightsService.java, insights/ProjectInsightsController.java, insights/InsightsData.java, bapi/BApiDatabaseTest.java.
**Interfaces:** overview(projectId,userId)->Overview; 위험 평가의 asOf/이슈 정의 공유.
- [ ] RED: 지연·완료 이슈·취소·미배정·날짜 부족·빈 프로젝트 테스트.
- [ ] GREEN: GET /overview 구현.
- [ ] Verify: BApiDatabaseTest overview 필터 및 HTTP 보안 검증.
- [ ] feat: 프로젝트 작업 현황 요약 API 추가 커밋.

### Task 3: 배정량 API
**Files:** insights 패키지 및 bapi/BApiDatabaseTest.java.
**Interfaces:** workload(projectId,userId)->Workload; S2/M4/L8/XL16, 공동 분할, 미배정 포함 분모.
- [ ] RED: 공동 배정·탈퇴 담당자·미배정·완료 제외·0분모 테스트.
- [ ] GREEN: GET /workload 구현, 최종 소수 둘째 자리 반올림.
- [ ] Verify: workload DB/HTTP 사례.
- [ ] feat: 팀원별 업무 배정량과 비중 API 추가 커밋.

### Task 4: 최근 회차와 연속 누락
**Files:** checkin/CheckinAnalyticsService.java, checkin/CheckinAnalyticsController.java, checkin/CheckinAnalyticsData.java, bapi/BApiDatabaseTest.java.
**Interfaces:** recent(projectId,userId,limit)->Recent; 기존 Status/Summary DTO 재사용.
- [ ] RED: 실제 프로젝트 최근 회차·0대상·pending·excluded·late·limit보다 긴 누락 테스트.
- [ ] GREEN: GET /checkins/recent; 묶음 대상·제출 읽기 및 전체 회차 streak 계산.
- [ ] Verify: 최근·streak DB/HTTP 사례.
- [ ] feat: 최근 체크인과 연속 누락 조회 API 추가 커밋.

### Task 5: 작업별 이력·본인 기본값
**Files:** checkin/CheckinAnalytics*, checkin/CheckinService.java, bapi/BApiDatabaseTest.java.
**Interfaces:** taskHistory(projectId,taskId,userId,beforeRoundId,limit)->TaskHistoryPage; defaults(memberId,roundId,targets)->개인 필드 복사, 기존 버전 유지.
- [ ] RED: 같은 회차 여러 제출자/회차커서/빈값/다른 사람 격리/작업 현재값 변경/권한 테스트.
- [ ] GREEN: GET /tasks/{taskId}/checkins 및 current의 개인 기본값 보완. 기존 Store 스냅샷·hash는 보존.
- [ ] Verify: history/default DB·HTTP 및 기존 CheckinDatabaseTest.
- [ ] feat: 작업별 체크인 기록과 이전 보고 기본값 보완 커밋.

### Task 6: 전체 검증·리뷰·PR·배포
**Files:** docs/backend-b-api-completion.md, 필요 시 테스트/수정.
- [ ] 실제 PostgreSQL 전체 테스트 및 bootJar, 새 서버 HTTP/API-docs 검증.
- [ ] 최신 원격 diff 대조와 독립 전체 브랜치 리뷰; 중요 지적은 재현 테스트 후 수정.
- [ ] 한글 PR 생성, CI 확인, 권한상 가능한 리뷰 승인·머지. 자기 PR 승인이 불가능하면 독립 검토 결과를 남기고 승인된 머지 권한 사용.
- [ ] Docker image 빌드 완료 확인, Oracle 기존 compose 경로/이미지 태그/DB 백업 확인 후 이미지 교체.
- [ ] 배포 health·Swagger·인증된 기존 시연 조회로 새 필드/API 확인; 쓰기 테스트 데이터는 운영에 생성하지 않는다.
- [ ] 결과·PR 링크·검증과 실제 배포 이미지 보고.
