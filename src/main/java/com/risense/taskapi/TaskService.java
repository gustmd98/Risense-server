package com.risense.taskapi;

import com.risense.checkin.CheckinLifecycle;

import com.risense.api.error.ApiException;
import com.risense.domain.member.ProjectMember;
import com.risense.domain.project.Project;
import com.risense.domain.task.*;
import com.risense.project.ProjectAccess;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TaskService {
    private final CheckinLifecycle checkins;
    private final ProjectAccess access;
    private final TaskRepository tasks;
    private final TaskAssigneeRepository assignees;
    private final TaskAssigneeHistoryRepository histories;
    private final TaskAssignmentService assignments;
    private final Clock clock;
    private final TaskArtifactRepository artifacts;
    private final com.risense.risk.TaskRiskReader risks;

    public TaskService(ProjectAccess access, TaskRepository tasks, TaskAssigneeRepository assignees,
            TaskAssigneeHistoryRepository histories, TaskAssignmentService assignments, Clock clock, CheckinLifecycle checkins, TaskArtifactRepository artifacts, com.risense.risk.TaskRiskReader risks) {
        this.risks=risks;
        this.artifacts = artifacts;
        this.checkins = checkins;
        this.access = access;
        this.tasks = tasks;
        this.assignees = assignees;
        this.histories = histories;
        this.assignments = assignments;
        this.clock = clock;
    }

    @Transactional
    public TaskResponse create(long projectId, long userId, TaskRequest request) {
        Project project = access.lockedProject(projectId);
        access.manager(projectId, userId);
        access.requireWritable(project);
        TaskDates.validate(request.startDate(), request.dueDate());
        int order;
        if (request.sortOrder() != null) order = request.sortOrder();
        else {
            int max = tasks.maxSortOrder(projectId);
            if (max == Integer.MAX_VALUE) throw new ApiException(HttpStatus.CONFLICT, "TASK_ORDER_LIMIT", "작업 정렬 순서 범위를 초과했습니다.");
            order = max + 1;
        }
        var task = Task.create(project, request.title(), request.size(), request.dueDate(), order, now());
        task.setStartDate(request.startDate());
        tasks.saveAndFlush(task);
        return response(task);
    }

    @Transactional(readOnly = true)
    public List<TaskResponse> list(long projectId, long userId) {
        readable(projectId, userId);
        var found = tasks.findByProject_IdOrderBySortOrderAscIdAsc(projectId);
        if (found.isEmpty()) return List.of();
        var byTask = assignees.findForTasks(found.stream().map(Task::getId).toList()).stream()
                .collect(Collectors.groupingBy(a -> a.getTask().getId()));
        var withArtifacts = new java.util.HashSet<>(artifacts.findTaskIdsWithArtifacts(projectId));
        var now=now();var asOf=com.risense.risk.TaskRisk.asOf(found.getFirst().getProject().getClosedAt(),now);
        var facts=risks.read(projectId,found.stream().map(Task::getId).toList());
        return found.stream().map(task -> evaluated(task,byTask.getOrDefault(task.getId(),List.of()),withArtifacts.contains(task.getId()),facts.getOrDefault(task.getId(),com.risense.risk.TaskRiskReader.Facts.EMPTY),asOf,now)).toList();
    }

    @Transactional(readOnly = true)
    public TaskResponse detail(long projectId, long taskId, long userId) {
        readable(projectId, userId);
        return response(task(projectId, taskId));
    }

    @Transactional
    public TaskResponse update(long projectId, long taskId, long userId, TaskRequest request) {
        writable(projectId, userId);
        var task = task(projectId, taskId);
        editable(task);
        var start = request.startDate() == null ? task.getStartDate() : request.startDate();
        TaskDates.validate(start, request.dueDate());
        checkins.beforeChange(projectId);
        task.setStartDate(start);
        task.setTitle(request.title());
        task.setSize(request.size());
        task.setDueDate(request.dueDate());
        if (request.sortOrder() != null) task.setSortOrder(request.sortOrder());
        task.setUpdatedAt(now());
        return response(task);
    }

    @Transactional
    public TaskResponse cancel(long projectId, long taskId, long userId) {
        writable(projectId, userId);
        var task = task(projectId, taskId);
        if (task.getStatus() != TaskStatus.CANCELLED) {
            checkins.beforeChange(projectId);
            task.cancel(now());
            checkins.cancelled(projectId, taskId);
        }
        return response(task);
    }

    @Transactional
    public TaskResponse setAssignees(long projectId, long taskId, long userId, AssigneeRequest request) {
        var actor = writable(projectId, userId);
        var task = task(projectId, taskId);
        editable(task);
        var now = now();
        if (assignments.replace(task, request.memberIds(), actor, now)) task.setUpdatedAt(now);
        return response(task);
    }

    @Transactional(readOnly = true)
    public List<AssigneeHistoryResponse> history(long projectId, long taskId, long userId) {
        readable(projectId, userId);
        task(projectId, taskId);
        return histories.findForTask(taskId).stream().map(AssigneeHistoryResponse::from).toList();
    }

    @Transactional
    public TaskResponse schedule(long projectId, long taskId, long userId, TaskScheduleRequest request) {
        writable(projectId, userId);
        var task = task(projectId, taskId);
        editable(task);
        if (request.expectedRevision() == null || request.expectedRevision() != task.getRevision())
            throw new ApiException(HttpStatus.CONFLICT, "TASK_VERSION_CONFLICT", "작업이 변경되었습니다. 다시 조회해주세요.");
        TaskDates.validate(request.startDate(), request.dueDate());
        checkins.beforeChange(projectId);
        task.setStartDate(request.startDate());
        task.setDueDate(request.dueDate());
        task.setUpdatedAt(now());
        return response(task);
    }

    private java.time.LocalDate today() { return java.time.LocalDate.now(clock.withZone(java.time.ZoneId.of("Asia/Seoul"))); }

    private void readable(long projectId, long userId) {
        access.project(projectId);
        access.approvedMember(projectId, userId);
    }

    private ProjectMember writable(long projectId, long userId) {
        var project = access.lockedProject(projectId);
        var actor = access.manager(projectId, userId);
        access.requireWritable(project);
        return actor;
    }

    private Task task(long projectId, long taskId) {
        return tasks.findByIdAndProject_Id(taskId, projectId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "프로젝트 작업을 찾을 수 없습니다."));
    }

    private void editable(Task task) {
        if (task.getStatus() == TaskStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "TASK_CANCELLED", "취소된 작업은 수정할 수 없습니다.");
        }
    }

    private TaskResponse response(Task task) {
        tasks.flush();
        var now=now();var asOf=com.risense.risk.TaskRisk.asOf(task.getProject().getClosedAt(),now);
        var facts=risks.read(task.getProject().getId(),List.of(task.getId())).getOrDefault(task.getId(),com.risense.risk.TaskRiskReader.Facts.EMPTY);
        return evaluated(task,assignees.findForTask(task.getId()),artifacts.existsByTask_Id(task.getId()),facts,asOf,now);
    }
    private TaskResponse evaluated(Task task,List<TaskAssignee> assigned,boolean hasArtifacts,com.risense.risk.TaskRiskReader.Facts facts,OffsetDateTime asOf,OffsetDateTime now){
        var risk=com.risense.risk.TaskRisk.evaluate(task.getStatus(),task.getStartDate(),task.getDueDate(),facts.total(),facts.completed(),facts.open(),asOf,now);
        return TaskResponse.from(task,assigned,asOf.atZoneSameInstant(com.risense.risk.TaskRisk.ZONE).toLocalDate(),hasArtifacts,risk);
    }
    private OffsetDateTime now() { return OffsetDateTime.now(clock); }
}
