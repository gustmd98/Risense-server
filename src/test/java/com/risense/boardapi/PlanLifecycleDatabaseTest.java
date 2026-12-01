package com.risense.boardapi;

import static org.assertj.core.api.Assertions.*;
import com.risense.api.error.ApiException;
import com.risense.checkin.CheckinHistoryService;
import com.risense.domain.task.TaskSize;
import com.risense.project.*;
import com.risense.report.*;
import com.risense.taskapi.*;
import com.risense.issue.TaskIssueService;
import com.risense.plan.*;
import com.risense.checkin.*;
import org.springframework.test.context.transaction.TestTransaction;
import java.util.concurrent.*;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties={"app.checkin.scheduler-enabled=false"})
@Import(PlanLifecycleDatabaseTest.Config.class)
@EnabledIfEnvironmentVariable(named="BOARD_TEST_DB",matches="disposable")
@Transactional
class PlanLifecycleDatabaseTest {
    static class TestClock extends Clock {
        Instant now=Instant.parse("2026-10-08T03:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return Clock.fixed(now,zone);}
        public Instant instant(){return now;}
    }
    @TestConfiguration static class Config { @Bean @Primary TestClock boardClock(){return new TestClock();} }
    @Autowired TestClock clock;
    @Autowired JdbcTemplate db;
    @Autowired TaskService tasks;
    @Autowired TaskTemplateService templates;
    @Autowired TaskRelationService relations;
    @Autowired ProjectReportService reports;
    @Autowired ProjectService projects;
    @Autowired CheckinHistoryService history;
    @Autowired TaskIssueService issues;
    @Autowired EntityManager em;
    @Autowired ProjectPlanService plans;
    @Autowired PlanStore planStore;
    @Autowired CheckinService checkins;
    @Autowired CheckinAnalyticsService analytics;
    @Autowired tools.jackson.databind.ObjectMapper json;
    long project,user,member,otherUser,otherMember,task;
    @BeforeEach void fixture() {
        clock.now=Instant.parse("2026-10-08T03:00:00Z");
        user=user("leader");otherUser=user("member");
        project=db.queryForObject("""
            INSERT INTO projects(title,class_name,deadline,checkin_time,checkin_frequency,status,created_by,created_at,updated_at)
            VALUES('board','class','2026-12-20','23:00',1,'IN_PROGRESS',?,?,?) RETURNING id
            """,Long.class,user,now(),now());
        db.update("INSERT INTO project_checkin_days VALUES(?,'THU')",project);
        member=member(user,"LEADER");otherMember=member(otherUser,"MEMBER");
        task=tasks.create(project,user,new TaskRequest("task",TaskSize.M,LocalDate.of(2026,12,20),null)).id();
        tasks.setAssignees(project,task,user,new AssigneeRequest(List.of(member,otherMember)));
    }
    @Test void deletionHidesProjectAndPreservesTaskPlanAndCheckinRecords() {
        db.update("UPDATE tasks SET start_date='2026-10-01' WHERE id=?",task);
        var checked=plans.check(project,user);
        plans.confirm(project,user,new PlanData.Confirm(checked.latestVersion(),checked.draftHash(),null,
            checked.warnings().stream().map(PlanData.Finding::id).toList()));
        em.flush();
        long rounds=db.queryForObject("SELECT count(*) FROM checkin_rounds WHERE project_id=?",Long.class,project);
        projects.close(project,user);
        projects.delete(project,user);
        em.flush();em.clear();
        assertThat(projects.list(user)).noneMatch(p->p.id()==project);
        assertThat(projects.list(otherUser)).noneMatch(p->p.id()==project);
        assertThatThrownBy(()->projects.detail(project,user)).isInstanceOfSatisfying(ApiException.class,
            e->assertThat(e.getCode()).isEqualTo("PROJECT_NOT_FOUND"));
        assertThatThrownBy(()->reports.report(project,user,100)).isInstanceOf(ApiException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM tasks WHERE id=?",Long.class,task)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM project_plan_versions WHERE project_id=?",Long.class,project)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM checkin_rounds WHERE project_id=?",Long.class,project)).isGreaterThanOrEqualTo(rounds);
    }

    OffsetDateTime now(){return clock.instant().atOffset(ZoneOffset.UTC);}
    long user(String name){return db.queryForObject("INSERT INTO users(email,password_hash,nickname,created_at) VALUES(?,'hash',?,?) RETURNING id",Long.class,UUID.randomUUID()+"@example.com",name,now());}
    long member(long uid,String role){return db.queryForObject("INSERT INTO project_members(project_id,user_id,role,join_status,requested_at,joined_at) VALUES(?,?,?,'APPROVED',?,?) RETURNING id",Long.class,project,uid,role,now(),now());}
    void conflict(Runnable action,String code){assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.getCode()).isEqualTo(code));}
    void dates(LocalDate start,LocalDate due) {
        var t=tasks.detail(project,task,user);
        tasks.schedule(project,task,user,new TaskScheduleRequest(start,due,t.revision()));
    }
    PlanData.Version confirm(String reason) {
        var check=plans.check(project,user);
        return plans.confirm(project,user,new PlanData.Confirm(check.latestVersion(),check.draftHash(),reason,
            check.warnings().stream().map(PlanData.Finding::id).toList()));
    }
    @Test void initialDraftErrorsAndManagerPermissionsAreEnforced() {
        assertThat(plans.status(project,user).planningStatus()).isEqualTo("DRAFT");
        var check=plans.check(project,user);
        assertThat(check.canConfirm()).isFalse();
        assertThat(check.errors()).extracting(PlanData.Finding::code).containsExactly("MISSING_DATES");
        conflict(()->confirm(null),"PLAN_HAS_ERRORS");
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));
        assertThat(plans.check(project,otherUser).canConfirm()).isFalse();
        var reviewed=plans.check(project,user);
        conflict(()->plans.confirm(project,otherUser,new PlanData.Confirm(0,reviewed.draftHash(),null,List.of())),"PROJECT_MANAGER_REQUIRED");
        conflict(()->plans.status(project,user("outsider")),"PROJECT_ACCESS_DENIED");
    }
    @Test void staleHashAndParentVersionPreventUnreviewedOrDuplicateConfirmations() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));
        var old=plans.check(project,user);
        tasks.update(project,task,user,new TaskRequest("changed",TaskSize.M,LocalDate.of(2026,10,9),null));
        conflict(()->plans.confirm(project,user,new PlanData.Confirm(0,old.draftHash(),null,List.of())),"PLAN_VERSION_CONFLICT");
        var check=plans.check(project,user);var first=confirm(null);
        assertThat(first.version()).isEqualTo(1);assertThat(first.snapshot().tasks().getFirst().title()).isEqualTo("changed");
        conflict(()->plans.confirm(project,user,new PlanData.Confirm(0,check.draftHash(),null,List.of())),"PLAN_VERSION_CONFLICT");
        conflict(()->confirm("same"),"PLAN_UNCHANGED");
        assertThat(plans.history(project,user)).hasSize(1);
    }
    @Test void confirmationRequiresExactCurrentWarningAcknowledgementsAndReconfirmationReason() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));
        tasks.setAssignees(project,task,user,new AssigneeRequest(List.of()));
        var check=plans.check(project,user);
        assertThat(check.warnings()).extracting(PlanData.Finding::code).containsExactly("UNASSIGNED");
        conflict(()->plans.confirm(project,user,new PlanData.Confirm(0,check.draftHash(),null,List.of())),"PLAN_WARNINGS_NOT_ACKNOWLEDGED");
        assertThat(confirm(null).acknowledgedWarningIds()).containsExactly(check.warnings().getFirst().id());
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,10));
        conflict(()->confirm(" "),"INVALID_PLAN_REASON");
        assertThat(confirm("scope agreed").version()).isEqualTo(2);
    }
    @Test void editingDatesDoesNotSilenceConfirmedDelayUntilReconfirmation() {
        dates(LocalDate.of(2026,10,5),LocalDate.of(2026,10,7));
        var first=confirm(null);
        assertThat(plans.context(project,user).alerts()).extracting(PlanData.Finding::code).contains("OVERDUE");
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,12));
        var pending=plans.status(project,user);
        assertThat(pending.planningStatus()).isEqualTo("CHANGES_PENDING");
        assertThat(pending.changes().tasks().getFirst().changedFields()).contains("startDate","dueDate");
        assertThat(plans.context(project,user).alerts()).extracting(PlanData.Finding::code).contains("OVERDUE");
        assertThat(plans.detail(project,1,user).snapshot()).isEqualTo(first.snapshot());
        confirm("more testing needed");
        assertThat(plans.context(project,user).alerts()).isEmpty();
        assertThat(plans.status(project,user).planningStatus()).isEqualTo("CONFIRMED");
        assertThat(plans.changes(project,2,1,user).tasks().getFirst().before().dueDate()).isEqualTo(LocalDate.of(2026,10,7));
        conflict(()->plans.detail(project,99,user),"PLAN_NOT_FOUND");
    }
    @Test void normalSubtaskProgressDoesNotMarkThePlanAsEdited() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));confirm(null);
        var child=relations.createChild(project,task,user,new RelationRequests.SubTaskSettings("child",member,null));
        relations.completeChild(project,task,child.id(),user,new RelationRequests.Completion(true));
        assertThat(tasks.detail(project,task,user).progress()).isEqualTo(100);
        assertThat(plans.status(project,user).hasUnconfirmedChanges()).isFalse();
        assertThat(plans.context(project,user).alerts()).isEmpty();
    }
    @Test void addingTaskOrChangingMembersIsVisibleInUnconfirmedChanges() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));confirm(null);
        long added=tasks.create(project,user,new TaskRequest("new",TaskSize.S,LocalDate.of(2026,10,10),null,LocalDate.of(2026,10,9))).id();
        assertThat(plans.status(project,user).changes().tasks()).extracting(PlanData.TaskChange::type).containsExactly("ADDED");
        tasks.cancel(project,task,user);
        var diff=plans.status(project,user).changes();
        assertThat(diff.tasks()).anySatisfy(t->{assertThat(t.taskId()).isEqualTo(task);assertThat(t.changedFields()).contains("cancelled");});
    }
    @Test void immutableSnapshotsCannotBeUpdatedInTheDatabase() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));var version=confirm(null);
        db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>)c->{
            var save=c.setSavepoint();
            try(var stmt=c.prepareStatement("UPDATE project_plan_versions SET reason='overwritten' WHERE id=?")) {
                stmt.setLong(1,version.id());assertThatThrownBy(stmt::executeUpdate).isInstanceOf(java.sql.SQLException.class);
            } finally {c.rollback(save);c.releaseSavepoint(save);}
            return null;
        });
        assertThat(plans.detail(project,1,user).reason()).isNull();
    }
    @Test void reconfirmationPreservesCurrentRoundTargetsAndHistoricalSubmissionContext() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));confirm(null);
        clock.now=Instant.parse("2026-10-14T15:00:00Z");
        var current=checkins.current(project,user);assertThat(current.canSubmit()).isTrue();
        var request=new CheckinData.Submit(UUID.randomUUID(),0L,current.targets().stream()
            .map(t->new CheckinData.Entry(t.taskId(),t.version(),null,t.current().issue().revision(),"help","next")).toList());
        var submitted=checkins.submit(project,current.round().id(),user,request,false);
        assertThat(submitted.plan().version()).isEqualTo(1);
        assertThat(submitted.plan().alerts()).extracting(PlanData.Finding::code).contains("OVERDUE");
        var targetCount=db.queryForObject("SELECT count(*) FROM checkin_targets WHERE round_id=?",Long.class,current.round().id());
        dates(LocalDate.of(2026,10,15),LocalDate.of(2026,10,20));confirm("new deadline agreed");
        var after=checkins.current(project,user);
        assertThat(after.round().id()).isEqualTo(current.round().id());assertThat(after.plan().version()).isEqualTo(2);
        assertThat(db.queryForObject("SELECT count(*) FROM checkin_targets WHERE round_id=?",Long.class,current.round().id())).isEqualTo(targetCount);
        assertThat(checkins.detail(project,current.round().id(),user)).isEqualTo(submitted);
        assertThat(checkins.submit(project,current.round().id(),user,request,false)).isEqualTo(submitted);
    }
    @Test void everyHistoryEndpointPreservesSubmittedPlanAfterReconfirmation() {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));confirm(null);
        clock.now=Instant.parse("2026-10-14T15:00:00Z");
        var current=checkins.current(project,user);
        var request=new CheckinData.Submit(UUID.randomUUID(),0L,current.targets().stream()
            .map(t->new CheckinData.Entry(t.taskId(),t.version(),null,t.current().issue().revision(),"help","next")).toList());
        var submitted=checkins.submit(project,current.round().id(),user,request,false);
        assertThat(submitted.plan().version()).isEqualTo(1);
        assertThat(submitted.plan().alerts()).isNotEmpty();
        dates(LocalDate.of(2026,10,15),LocalDate.of(2026,10,20));confirm("new deadline agreed");
        assertThat(checkins.current(project,user).plan().version()).isEqualTo(2);
        assertThat(checkins.current(project,user).submission()).isEqualTo(submitted);
        assertThat(checkins.detail(project,current.round().id(),user)).isEqualTo(submitted);
        assertThat(history.mine(project,user,null,20).items().getFirst().submission()).isEqualTo(submitted);
        assertThat(history.status(project,current.round().id(),user).members().stream()
            .filter(m->m.memberId()==member).findFirst().orElseThrow().submission()).isEqualTo(submitted);
        var recent=analytics.recent(project,user,3).rounds().stream()
            .filter(r->r.round().id()==current.round().id()).findFirst().orElseThrow();
        var taskSubmission=analytics.taskHistory(project,task,user,null,20).items().getFirst().submissions().getFirst();
        org.assertj.core.api.SoftAssertions.assertSoftly(soft->{
            soft.assertThat(recent.members().stream().filter(m->m.memberId()==member).findFirst().orElseThrow().submission())
                .as("recent must return the same saved submission").isEqualTo(submitted);
            soft.assertThat(json.valueToTree(taskSubmission).path("plan"))
                .as("task history must include the saved plan context").isEqualTo(json.valueToTree(submitted.plan()));
        });
        db.update("UPDATE checkin_submissions SET plan_context=NULL WHERE round_id=? AND member_id=?",current.round().id(),member);
        assertThat(checkins.detail(project,current.round().id(),user).plan()).isNull();
        assertThat(analytics.recent(project,user,3).rounds().stream().filter(r->r.round().id()==current.round().id())
            .findFirst().orElseThrow().members().stream().filter(m->m.memberId()==member).findFirst().orElseThrow().submission().plan()).isNull();
        assertThat(json.valueToTree(analytics.taskHistory(project,task,user,null,20).items().getFirst().submissions().getFirst()).path("plan").isNull()).isTrue();
    }
    @Test void finalReportShowsInitialFinalCurrentDatesAndActualCompletionSeparately() {
        dates(LocalDate.of(2026,10,5),LocalDate.of(2026,10,7));confirm(null);
        dates(LocalDate.of(2026,10,5),LocalDate.of(2026,10,9));confirm("deadline agreed");
        clock.now=Instant.parse("2026-10-10T03:00:00Z");
        var child=relations.createChild(project,task,user,new RelationRequests.SubTaskSettings("finished",member,null));
        relations.completeChild(project,task,child.id(),user,new RelationRequests.Completion(true));
        projects.close(project,user);
        var report=reports.report(project,user,100);var comparison=report.planComparison();
        assertThat(comparison.hasConfirmedPlan()).isTrue();assertThat(comparison.versions()).hasSize(2);
        var row=comparison.tasks().getFirst();
        assertThat(row.initialDueDate()).isEqualTo(LocalDate.of(2026,10,7));
        assertThat(row.finalDueDate()).isEqualTo(LocalDate.of(2026,10,9));
        assertThat(row.completionDeltaDaysFromInitial()).isEqualTo(3);assertThat(row.completionDeltaDaysFromFinal()).isEqualTo(1);
        assertThat(row.actualCompletedAt()).isNotNull();
        assertThat(plans.detail(project,1,user).version()).isEqualTo(1);
        conflict(()->confirm("closed"),"PROJECT_NOT_WRITABLE");
    }
    @Test void concurrentConfirmationsCreateExactlyOneVersion() throws Exception {
        dates(LocalDate.of(2026,10,8),LocalDate.of(2026,10,9));var check=plans.check(project,user);
        var request=new PlanData.Confirm(0,check.draftHash(),null,List.of());
        TestTransaction.flagForCommit();TestTransaction.end();
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        Callable<String> action=()->{start.await();try{plans.confirm(project,user,request);return "OK";}catch(ApiException e){return e.getCode();}};
        try {
            var a=pool.submit(action);var b=pool.submit(action);start.countDown();
            assertThat(List.of(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS))).containsExactlyInAnyOrder("OK","PLAN_VERSION_CONFLICT");
            assertThat(plans.history(project,user)).hasSize(1);
        } finally {pool.shutdownNow();}
    }
}
