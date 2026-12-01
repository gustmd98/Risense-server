package com.risense.taskapi;

import com.risense.domain.task.*;
import com.risense.risk.TaskRisk;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record TaskResponse(Long id, Long projectId, String title, TaskSize size, TaskStatus status,
        Integer progress, LocalDate dueDate, Integer sortOrder, List<Assignee> assignees,
        OffsetDateTime cancelledAt, OffsetDateTime completedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt,
        LocalDate startDate, long revision, @io.swagger.v3.oas.annotations.media.Schema(description="일정 대비 진행 부족 점수 0~100. 날짜 부족·취소는 null. 프로젝트 종합 점수가 아닙니다.", example="60") Double riskScore, boolean overdue, boolean dueSoon,
        boolean missingCompletionEvidence, TaskRisk.Level riskLevel, TaskRisk.Status riskAssessmentStatus,
        java.math.BigDecimal expectedProgress, java.math.BigDecimal actualProgress, List<TaskRisk.Reason> riskReasons,
        List<String> riskDataWarnings, boolean hasOpenIssue, OffsetDateTime riskAsOf, OffsetDateTime riskCalculatedAt, String riskRuleVersion) {
    public record Assignee(Long memberId, String nickname, OffsetDateTime assignedAt) {}
    static TaskResponse from(Task task, List<TaskAssignee> assignments) {
        return from(task, assignments, null, false);
    }
    static TaskResponse from(Task task, List<TaskAssignee> assignments, LocalDate today, boolean hasArtifacts) {
        var now = today == null ? OffsetDateTime.now(java.time.ZoneOffset.UTC) : today.atStartOfDay(TaskRisk.ZONE).toOffsetDateTime();
        return from(task,assignments,today,hasArtifacts,TaskRisk.evaluate(task.getStatus(),task.getStartDate(),task.getDueDate(),0,0,false,TaskRisk.asOf(task.getProject().getClosedAt(),now),now));
    }
    static TaskResponse from(Task task, List<TaskAssignee> assignments, LocalDate today, boolean hasArtifacts, TaskRisk.Assessment risk) {
        boolean active = task.getStatus() != TaskStatus.DONE && task.getStatus() != TaskStatus.CANCELLED;
        boolean overdue = active && today != null && task.getDueDate() != null && task.getDueDate().isBefore(today);
        boolean dueSoon = active && today != null && task.getDueDate() != null
                && !task.getDueDate().isBefore(today) && !task.getDueDate().isAfter(today.plusDays(3));
        return new TaskResponse(task.getId(), task.getProject().getId(), task.getTitle(), task.getSize(),
                task.getStatus(), task.getProgress(), task.getDueDate(), task.getSortOrder(), assignments.stream()
                .map(a -> new Assignee(a.getMember().getId(), a.getMember().getUser().getNickname(), a.getAssignedAt())).toList(),
                task.getCancelledAt(), task.getCompletedAt(), task.getCreatedAt(), task.getUpdatedAt(),
                task.getStartDate(), task.getRevision(), risk.score(), overdue, dueSoon,
                task.getStatus() == TaskStatus.DONE && !hasArtifacts, risk.level(), risk.status(),risk.expectedProgress(),risk.actualProgress(),risk.reasons(),risk.warnings(),risk.hasOpenIssue(),risk.asOf(),risk.calculatedAt(),risk.ruleVersion());
    }
}
