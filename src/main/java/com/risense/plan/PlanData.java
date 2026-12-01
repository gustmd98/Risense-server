package com.risense.plan;

import com.risense.domain.task.TaskStatus;
import jakarta.validation.constraints.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.*;
import java.util.*;

public final class PlanData {
    private PlanData() {}
    @Schema(name="PlanMember")
    public record Member(long memberId, String nickname, String role) {}
    @Schema(name="PlanTask")
    public record Task(long taskId, String title, String size, LocalDate startDate, LocalDate dueDate,
            int sortOrder, boolean cancelled, List<Long> assigneeMemberIds, List<Long> prerequisiteIds) {}
    @Schema(name="PlanSnapshot")
    public record Snapshot(long projectId, String projectTitle, LocalDate deadline, List<Member> members, List<Task> tasks) {}
    @Schema(name="PlanActual")
    public record Actual(TaskStatus status, int progress, OffsetDateTime completedAt) {}
    @Schema(name="PlanCurrent")
    public record Current(Snapshot snapshot, Map<Long, Actual> actual) {}
    @Schema(name="PlanFinding")
    public record Finding(String id, String code, String severity, Long taskId, String taskTitle,
            List<Long> relatedTaskIds, String title, String message, String recommendedAction) {}
    @Schema(name="PlanCheck")
    public record Check(String draftHash, int latestVersion, boolean canConfirm, List<Finding> errors, List<Finding> warnings) {}
    @Schema(name="PlanConfirm")
    public record Confirm(@NotNull @Min(0) Integer expectedLatestVersion,
            @NotBlank @Pattern(regexp="[a-f0-9]{64}") String expectedDraftHash,
            @Size(max=1000) String reason, @NotNull List<@NotBlank String> acknowledgedWarningIds) {}
    @Schema(name="PlanVersion")
    public record Version(long id, int version, long confirmedByMemberId, String confirmedByNickname,
            OffsetDateTime confirmedAt, String reason, String draftHash, Snapshot snapshot,
            List<Finding> warnings, List<String> acknowledgedWarningIds) {}
    @Schema(name="PlanVersionSummary")
    public record VersionSummary(int version, long confirmedByMemberId, String confirmedByNickname,
            OffsetDateTime confirmedAt, String reason) {}
    @Schema(name="PlanTaskChange")
    public record TaskChange(long taskId, String type, List<String> changedFields, Task before, Task after) {}
    @Schema(name="PlanChanges")
    public record Changes(int fromVersion, Integer toVersion, List<String> projectFields, List<TaskChange> tasks) {}
    @Schema(name="PlanStatus")
    public record Status(String planningStatus, int latestVersion, boolean hasUnconfirmedChanges,
            String draftHash, Snapshot draft, Version latestPlan, Changes changes) {}
    @Schema(name="PlanContext")
    public record Context(int version, boolean hasUnconfirmedChanges, OffsetDateTime diagnosedAt, List<Finding> alerts) {}
    @Schema(name="PlanComparisonTask")
    public record ComparisonTask(long taskId, String title, boolean initiallyPlanned, boolean finallyPlanned,
            LocalDate initialStartDate, LocalDate initialDueDate, LocalDate finalStartDate, LocalDate finalDueDate,
            LocalDate currentStartDate, LocalDate currentDueDate, TaskStatus status, OffsetDateTime actualCompletedAt,
            Long completionDeltaDaysFromInitial, Long completionDeltaDaysFromFinal) {}
    @Schema(name="PlanComparison")
    public record Comparison(boolean hasConfirmedPlan, boolean hasUnconfirmedChanges,
            VersionSummary initialPlan, VersionSummary finalPlan, List<VersionSummary> versions,
            List<ComparisonTask> tasks) {}
}
