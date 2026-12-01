package com.risense.bapi;

import static org.assertj.core.api.Assertions.*;
import com.risense.api.error.ApiException;
import com.risense.domain.task.*;
import com.risense.taskapi.*;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties={"app.checkin.scheduler-enabled=false"})
@Import(BApiDatabaseTest.Config.class)
@EnabledIfEnvironmentVariable(named="B_API_TEST_DB",matches="disposable")
@Transactional
class BApiDatabaseTest {
    static class MutableClock extends Clock {
        Instant value=Instant.parse("2026-12-08T15:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return Clock.fixed(value,zone);}
        public Instant instant(){return value;}
    }
    @TestConfiguration static class Config {@Bean @Primary MutableClock apiClock(){return new MutableClock();}}
    @Autowired org.springframework.web.context.WebApplicationContext context;
    @Autowired MutableClock clock;
    @Autowired JdbcTemplate db;
    @Autowired EntityManager em;
    @Autowired TaskService tasks;
    @Autowired com.risense.checkin.CheckinService checkins;
    @Autowired tools.jackson.databind.ObjectMapper json;
    @Autowired com.risense.checkin.CheckinAnalyticsService analytics;
    @Autowired com.risense.insights.ProjectInsightsService insights;
    long project,user,member,otherUser,otherMember,task;
    @BeforeEach void setup(){
        clock.value=Instant.parse("2026-12-08T15:00:00Z");
        user=user("leader");otherUser=user("member");
        project=db.queryForObject("INSERT INTO projects(title,deadline,checkin_time,checkin_frequency,status,created_by,created_at,updated_at) VALUES('api','2026-12-20','23:00',1,'IN_PROGRESS',?,?,?) RETURNING id",Long.class,user,now(),now());
        db.update("INSERT INTO project_checkin_days VALUES(?,'THU')",project);
        member=member(user,"LEADER");otherMember=member(otherUser,"MEMBER");
        task=task("first","M","IN_PROGRESS","2026-12-01","2026-12-10");
    }
    OffsetDateTime now(){return clock.instant().atOffset(ZoneOffset.UTC);}
    long user(String name){return db.queryForObject("INSERT INTO users(email,password_hash,nickname,created_at) VALUES(?,'hash',?,?) RETURNING id",Long.class,UUID.randomUUID()+"@example.com",name,now());}
    long member(long uid,String role){return db.queryForObject("INSERT INTO project_members(project_id,user_id,role,join_status,requested_at,joined_at) VALUES(?,?,?,'APPROVED',?,?) RETURNING id",Long.class,project,uid,role,now().minusMonths(1),now().minusMonths(1));}
    long task(String name,String size,String state,String start,String due){return db.queryForObject("INSERT INTO tasks(project_id,title,size,status,progress,sort_order,start_date,due_date,created_at,updated_at) VALUES(?,?,?,?,0,0,CAST(? AS date),CAST(? AS date),?,?) RETURNING id",Long.class,project,name,size,state,start,due,now(),now());}
    void child(long tid,boolean done){db.update("INSERT INTO sub_tasks(task_id,title,completed,sort_order) VALUES(?,'child',?,0)",tid,done);}
    void assign(long tid,long mid){db.update("INSERT INTO task_assignees VALUES(?,?,?)",tid,mid,now());}
    void denied(Runnable action,String code){assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.getCode()).isEqualTo(code));}
    @Test void taskRiskReadsRealChildrenConsistentlyAndFreezesClosedTime() throws Exception {
        for(int i=0;i<10;i++)child(task,i<2);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/projects/"+project+"/tasks/"+task).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j->j.subject(Long.toString(otherUser)))))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.riskScore").value(60))
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.riskRuleVersion").value("task-risk-v1"));
        var detail=tasks.detail(project,task,otherUser);
        assertThat(detail.riskScore()).isEqualTo(60d);assertThat(detail.actualProgress()).isEqualByComparingTo("20");
        assertThat(tasks.list(project,user).getFirst().riskScore()).isEqualTo(detail.riskScore());
        var changed=tasks.update(project,task,user,new TaskRequest("renamed",TaskSize.M,LocalDate.of(2026,12,10),null));
        assertThat(changed.riskScore()).isEqualTo(detail.riskScore());
        var assigned=tasks.setAssignees(project,task,user,new AssigneeRequest(List.of(member)));
        assertThat(assigned.riskScore()).isEqualTo(detail.riskScore());
        db.update("UPDATE projects SET status='CLOSED',closed_at=? WHERE id=?",now(),project);em.clear();
        clock.value=clock.value.plus(Duration.ofDays(100));
        assertThat(tasks.detail(project,task,user).riskScore()).isEqualTo(detail.riskScore());
        assertThat(tasks.detail(project,task,user).riskAsOf().toInstant()).isEqualTo(detail.riskAsOf().toInstant());
        denied(()->tasks.detail(project,task,user("outsider")),"PROJECT_ACCESS_DENIED");
    }
    @Test void overviewCountsIndependentSignalsAndTreatsMissingDatesAsUnknown(){
        assign(task,member);
        long late=task("late","S","TODO","2026-12-01","2026-12-08");
        long done=task("done","L","DONE",null,null);
        task("cancelled","XL","CANCELLED",null,null);
        task("undated","M","TODO",null,null);
        db.update("INSERT INTO task_issues(task_id,open,revision,content) VALUES(?,true,1,'issue'),(?,true,1,'issue')",late,done);
        var result=insights.overview(project,otherUser);
        assertThat(result.totalTasks()).isEqualTo(4);assertThat(result.completedTasks()).isEqualTo(1);
        assertThat(result.overdueTasks()).isEqualTo(1);assertThat(result.openIssueTasks()).isEqualTo(2);
        assertThat(result.unassignedTasks()).isEqualTo(2);assertThat(result.cancelledTasks()).isEqualTo(1);
        assertThat(result.riskUnassessableTasks()).isEqualTo(1);
        denied(()->insights.overview(project,user("outside")),"PROJECT_ACCESS_DENIED");
    }

    @Test void workloadSplitsSharedTasksKeepsUnassignedAndExcludesCompleted(){
        assign(task,member);assign(task,otherMember);
        task("unassigned","L","TODO",null,null);task("done","XL","DONE",null,null);
        task("cancelled","XL","CANCELLED",null,null);
        var result=insights.workload(project,otherUser);
        assertThat(result.totalWorkload()).isEqualByComparingTo("12");
        assertThat(result.unassignedWorkload()).isEqualByComparingTo("8");
        assertThat(result.members()).hasSize(2);
        assertThat(result.members().getFirst().assignedWorkload()).isEqualByComparingTo("2");
        assertThat(result.members().getFirst().sharePercent()).isEqualByComparingTo("16.67");
        db.update("UPDATE tasks SET status='DONE' WHERE project_id=?",project);em.clear();
        var empty=insights.workload(project,user);
        assertThat(empty.totalWorkload()).isZero();assertThat(empty.unassignedSharePercent()).isNull();
        assertThat(empty.members()).allSatisfy(m->assertThat(m.sharePercent()).isNull());
    }

    long round(String day,long mid,String state){
        var date=LocalDate.parse(day);var open=date.atStartOfDay(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
        Long schedule=db.query("SELECT id FROM checkin_schedules WHERE project_id=?",(rs,n)->rs.getLong(1),project).stream().findFirst().orElse(null);
        if(schedule==null)schedule=db.queryForObject("INSERT INTO checkin_schedules(project_id,effective_at,weekdays,next_date) VALUES(?,?,'THU','2027-01-07') RETURNING id",Long.class,project,now().minusMonths(2));
        long id=db.queryForObject("INSERT INTO checkin_rounds(project_id,schedule_id,scheduled_date,opens_at,deadline_at,late_until_at) VALUES(?,?,?,?,?,?) RETURNING id",Long.class,project,schedule,date,open,open.plusDays(1),open.plusDays(1));
        db.update("INSERT INTO checkin_participants(round_id,member_id,joined_at,excluded_reason) VALUES(?,?,?,?)",id,mid,now().minusMonths(1),state.equals("EXCLUDED")?"PROJECT_CLOSED":null);
        db.update("INSERT INTO checkin_targets(round_id,member_id,task_id,title_at_open) VALUES(?,?,?,'original')",id,mid,task);
        if(state.equals("ON_TIME")||state.equals("LATE"))db.update("INSERT INTO checkin_submissions VALUES(?,?,1,?,?,?,'[]'::jsonb)",id,mid,state.equals("LATE"),open.plusHours(1),open.plusHours(1));
        return id;
    }
    @Test void recentShowsThreeRoundsButCountsLongerStreakSkippingPendingAndExclusions(){
        round("2026-12-01",member,"LATE");round("2026-12-02",member,"MISSED");round("2026-12-03",member,"MISSED");
        round("2026-12-04",member,"EXCLUDED");round("2026-12-05",member,"MISSED");round("2026-12-06",member,"MISSED");round("2026-12-09",member,"PENDING");
        var result=analytics.recent(project,otherUser,3);
        assertThat(result.rounds()).hasSize(3);assertThat(result.rounds().getFirst().members().getFirst().status()).isEqualTo("PENDING");
        assertThat(result.members().stream().filter(m->m.memberId()==member).findFirst().orElseThrow().consecutiveMissedCount()).isEqualTo(4);
        assertThat(result.members().stream().filter(m->m.memberId()==otherMember).findFirst().orElseThrow().consecutiveMissedCount()).isZero();
        denied(()->analytics.recent(project,user,0),"INVALID_REQUEST");
        denied(()->analytics.recent(project,user,11),"INVALID_REQUEST");
    }

    com.risense.checkin.CheckinData.TaskSnapshot snapshot(String title,String request,String next){
        return new com.risense.checkin.CheckinData.TaskSnapshot(task,title,"M","IN_PROGRESS",25,LocalDate.of(2026,12,10),clock.instant(),List.of(member),4,1,List.of(),List.of(),new com.risense.checkin.CheckinData.Issue(false,null,0,null,null,null,null),request,next);
    }
    void saved(long rid,long mid,String title,String request,String next){
        db.update("UPDATE checkin_submissions SET snapshot=CAST(? AS jsonb) WHERE round_id=? AND member_id=?",json.writeValueAsString(List.of(snapshot(title,request,next))),rid,mid);
    }
    @Test void taskHistoryKeepsWholeRoundAndOriginalSnapshotWhileDefaultsUseOnlyOwnLatest(){
        long first=round("2026-12-01",member,"ON_TIME");saved(first,member,"old title","old request","old next");
        db.update("INSERT INTO checkin_participants(round_id,member_id,joined_at) VALUES(?,?,?)",first,otherMember,now().minusMonths(1));
        db.update("INSERT INTO checkin_submissions VALUES(?,?,1,false,?,?,CAST(? AS jsonb))",first,otherMember,now(),now(),json.writeValueAsString(List.of(snapshot("other snapshot","private-other","next-other"))));
        long latest=round("2026-12-05",member,"ON_TIME");saved(latest,member,"latest title","",null);
        long current=round("2026-12-09",member,"PENDING");
        var page=analytics.taskHistory(project,task,otherUser,null,1);
        assertThat(page.items()).hasSize(1);assertThat(page.items().getFirst().round().id()).isEqualTo(latest);
        assertThat(page.nextBeforeRoundId()).isEqualTo(latest);
        var older=analytics.taskHistory(project,task,user,page.nextBeforeRoundId(),1);
        assertThat(older.items().getFirst().submissions()).hasSize(2);assertThat(older.nextBeforeRoundId()).isNull();
        assertThat(older.items().getFirst().submissions().getFirst().task().title()).isEqualTo("old title");
        var target=checkins.current(project,user).targets().getFirst();
        assertThat(target.current().requestToTeam()).isEmpty();assertThat(target.current().nextAction()).isNull();
        assertThat(target.current().title()).isEqualTo("first");
        var request=new com.risense.checkin.CheckinData.Submit(UUID.randomUUID(),0L,List.of(new com.risense.checkin.CheckinData.Entry(task,target.version(),null,0,"new request","new next")));
        checkins.submit(project,current,user,request,false);
        var same=checkins.current(project,user);
        assertThat(same.submission().tasks().getFirst().requestToTeam()).isEqualTo("new request");
        assertThat(same.targets().getFirst().current().requestToTeam()).isEqualTo("new request");
        checkins.submit(project,current,user,new com.risense.checkin.CheckinData.Submit(UUID.randomUUID(),1L,List.of(new com.risense.checkin.CheckinData.Entry(task,same.targets().getFirst().version(),null,0,null,null))),true);
        assertThat(checkins.current(project,user).targets().getFirst().current().requestToTeam()).isNull();
        denied(()->analytics.taskHistory(project,Long.MAX_VALUE,user,null,20),"TASK_NOT_FOUND");
        denied(()->analytics.taskHistory(project,task,user,0L,20),"INVALID_REQUEST");
    }

    @Test void allNewHttpRoutesEnforceMembershipAndValidatePagination() throws Exception {
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
        String base="/api/projects/"+project;
        long outsider=user("outsider");
        for(String path:List.of(base+"/overview",base+"/workload",base+"/checkins/recent",base+"/tasks/"+task+"/checkins")){
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j->j.subject(Long.toString(otherUser))))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j->j.subject(Long.toString(outsider))))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
        for(String path:List.of(base+"/checkins/recent?limit=0",base+"/checkins/recent?limit=11",base+"/tasks/"+task+"/checkins?beforeRoundId=0",base+"/tasks/"+task+"/checkins?limit=101"))
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j->j.subject(Long.toString(user))))).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
    }
    @Test void formerAssigneesAreNotIncludedAndEmptyProjectHasZeroCounts(){
        assign(task,member);assign(task,otherMember);
        db.update("UPDATE project_members SET join_status='REMOVED' WHERE id=?",otherMember);em.clear();
        var result=insights.workload(project,user);
        assertThat(result.members()).hasSize(1);assertThat(result.members().getFirst().assignedWorkload()).isEqualByComparingTo("4");
        assertThat(result.members().getFirst().sharePercent()).isEqualByComparingTo("100");
        db.update("DELETE FROM task_assignees WHERE task_id=?",task);db.update("DELETE FROM tasks WHERE id=?",task);em.clear();
        assertThat(insights.overview(project,user).totalTasks()).isZero();
        assertThat(insights.workload(project,user).members().getFirst().sharePercent()).isNull();
    }

    @Test void sharedWorkloadRetainsExactFractionsUntilFinalPercentRounding(){
        long third=member(user("third"),"MEMBER");
        long second=task("second","M","TODO",null,null),last=task("third","M","TODO",null,null);
        for(long tid:List.of(task,second,last))for(long mid:List.of(member,otherMember,third))assign(tid,mid);
        for(int i=0;i<7;i++)task("unassigned XL","XL","TODO",null,null);
        task("unassigned M","M","TODO",null,null);
        var result=insights.workload(project,user);
        assertThat(result.totalWorkload()).isEqualByComparingTo("128");
        assertThat(result.members()).allSatisfy(m->{assertThat(m.assignedWorkload()).isEqualByComparingTo("4");assertThat(m.sharePercent()).isEqualByComparingTo("3.13");});
    }

}
