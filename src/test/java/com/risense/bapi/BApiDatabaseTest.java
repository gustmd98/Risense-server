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

}
