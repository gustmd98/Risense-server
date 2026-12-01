package com.risense.plan;

import static org.assertj.core.api.Assertions.*;
import static com.risense.plan.PlanData.*;
import com.risense.domain.task.TaskStatus;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class PlanRulesTest {
    private final LocalDate day=LocalDate.of(2026,12,5);
    private Task task(long id,LocalDate start,LocalDate due,List<Long> assignees,List<Long> prerequisites,boolean cancelled){
        return new Task(id,"task "+id,"M",start,due,0,cancelled,assignees,prerequisites);
    }
    private Snapshot snapshot(Task... tasks){return new Snapshot(1,"project",day.plusDays(10),List.of(new Member(1,"leader","LEADER")),List.of(tasks));}
    @Test void detectsBlockingDatesAndMissingActiveTasks() {
        assertThat(PlanRules.review(snapshot()).errors()).extracting(Finding::code).containsExactly("NO_ACTIVE_TASKS");
        var a=task(1,null,null,List.of(1L),List.of(),false);
        var b=task(2,day.plusDays(2),day,List.of(1L),List.of(),false);
        var c=task(3,day,day.plusDays(11),List.of(1L),List.of(),false);
        assertThat(PlanRules.review(snapshot(a,b,c)).errors()).extracting(Finding::code)
            .containsExactly("MISSING_DATES","INVALID_DATES","AFTER_PROJECT_DEADLINE");
    }
    @Test void unassignedAndSameDayDependencyAreWarningsRatherThanErrors() {
        var a=task(1,day.minusDays(1),day,List.of(1L),List.of(),false);
        var b=task(2,day,day.plusDays(1),List.of(),List.of(1L),false);
        var review=PlanRules.review(snapshot(a,b));assertThat(review.errors()).isEmpty();
        assertThat(review.warnings()).extracting(Finding::code).containsExactly("UNASSIGNED","PREREQUISITE_DATE_CONFLICT");
    }
    @Test void invalidAssigneesAndCyclesAreRejected() {
        var a=task(1,day,day,List.of(99L),List.of(2L),false);
        var b=task(2,day,day,List.of(1L),List.of(1L),false);
        assertThat(PlanRules.review(snapshot(a,b)).errors()).extracting(Finding::code).contains("INVALID_ASSIGNEE","DEPENDENCY_CYCLE");
    }
    @Test void cancelledTasksDoNotRequireDatesButCancelledPrerequisiteNeedsConfirmation() {
        var a=task(1,null,null,List.of(),List.of(),true);
        var b=task(2,day,day,List.of(1L),List.of(1L),false);
        var review=PlanRules.review(snapshot(a,b));assertThat(review.errors()).isEmpty();
        assertThat(review.warnings()).extracting(Finding::code).containsExactly("CANCELLED_PREREQUISITE");
    }
    @Test void diagnosticsUseConfirmedDatesRatherThanEditedDates() {
        var original=task(1,day.minusDays(2),day.minusDays(1),List.of(1L),List.of(),false);
        var edited=task(1,day.plusDays(2),day.plusDays(4),List.of(1L),List.of(),false);
        var current=new Current(snapshot(edited),Map.of(1L,new Actual(TaskStatus.TODO,0,null)));
        assertThat(PlanRules.diagnose(snapshot(original),current,day)).extracting(Finding::code)
            .containsExactly("START_CHECK_REQUIRED","OVERDUE");
        assertThat(PlanRules.diagnose(snapshot(edited),current,day)).isEmpty();
    }
    @Test void predecessorAlertIsOnlyOnOrAfterConfirmedStartAndDisappearsWhenDone() {
        var a=task(1,day.minusDays(2),day.minusDays(1),List.of(1L),List.of(),false);
        var b=task(2,day,day.plusDays(2),List.of(1L),List.of(1L),false);
        var baseline=snapshot(a,b);
        var actual=Map.of(1L,new Actual(TaskStatus.IN_PROGRESS,50,null),2L,new Actual(TaskStatus.TODO,0,null));
        var alerts=PlanRules.diagnose(baseline,new Current(baseline,actual),day);
        assertThat(alerts).filteredOn(f->f.code().equals("PREDECESSOR_INCOMPLETE")).singleElement()
            .satisfies(f->assertThat(f.relatedTaskIds()).containsExactly(1L));
        assertThat(PlanRules.diagnose(baseline,new Current(baseline,actual),day.minusDays(1))).noneMatch(f->f.code().equals("PREDECESSOR_INCOMPLETE"));
        var completed=Map.of(1L,new Actual(TaskStatus.DONE,100,null),2L,new Actual(TaskStatus.TODO,0,null));
        assertThat(PlanRules.diagnose(baseline,new Current(baseline,completed),day)).isEmpty();
    }
    @Test void completedTasksAreNotLateAndCancellationRequiresPlanReview() {
        var a=task(1,day.minusDays(3),day.minusDays(1),List.of(1L),List.of(),false);
        assertThat(PlanRules.diagnose(snapshot(a),new Current(snapshot(a),Map.of(1L,new Actual(TaskStatus.DONE,100,null))),day)).isEmpty();
        assertThat(PlanRules.diagnose(snapshot(a),new Current(snapshot(a),Map.of(1L,new Actual(TaskStatus.CANCELLED,0,null))),day))
            .extracting(Finding::code).containsExactly("PLANNED_TASK_CANCELLED");
        assertThat(PlanRules.diagnose(null,new Current(snapshot(a),Map.of()),day)).extracting(Finding::code).containsExactly("NO_CONFIRMED_PLAN");
    }
    @Test void changesIdentifyAddedDatesAssigneesAndCancellation() {
        var a=task(1,day,day,List.of(1L),List.of(),false);
        var b=task(1,day,day.plusDays(1),List.of(),List.of(),true);
        var c=task(2,day,day,List.of(1L),List.of(),false);
        var diff=PlanRules.changes(snapshot(a),snapshot(b,c),1,2);
        assertThat(diff.tasks()).hasSize(2);
        assertThat(diff.tasks().getFirst().changedFields()).containsExactly("dueDate","cancelled","assigneeMemberIds");
        assertThat(diff.tasks().get(1).type()).isEqualTo("ADDED");
    }
}
