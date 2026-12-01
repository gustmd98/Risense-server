package com.risense.insights;

import com.risense.domain.task.*;
import com.risense.domain.member.*;
import com.risense.project.ProjectAccess;
import com.risense.risk.*;
import java.time.*;
import java.math.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly=true)
public class ProjectInsightsService {
    private final ProjectAccess access;
    private final TaskRepository tasks;
    private final TaskAssigneeRepository assignees;
    private final ProjectMemberRepository members;
    private final TaskRiskReader risks;
    private final Clock clock;
    public ProjectInsightsService(ProjectAccess access,TaskRepository tasks,TaskAssigneeRepository assignees,ProjectMemberRepository members,TaskRiskReader risks,Clock clock){
        this.access=access;this.tasks=tasks;this.assignees=assignees;this.members=members;this.risks=risks;this.clock=clock;
    }
    private record Context(List<Task> tasks,List<ProjectMember> members,Map<Long,List<Long>> assigned,OffsetDateTime asOf,OffsetDateTime now){}
    private Context load(long projectId,long userId){
        var project=access.project(projectId);access.approvedMember(projectId,userId);
        var now=OffsetDateTime.now(clock);var asOf=TaskRisk.asOf(project.getClosedAt(),now);
        var found=tasks.findByProject_IdOrderBySortOrderAscIdAsc(projectId);
        var team=members.findTeam(projectId,MemberStatus.APPROVED);
        var approved=new HashSet<Long>();team.forEach(m->approved.add(m.getId()));
        var assigned=new HashMap<Long,List<Long>>();
        if(!found.isEmpty())for(var a:assignees.findForTasks(found.stream().map(Task::getId).toList()))
            if(approved.contains(a.getMember().getId()))assigned.computeIfAbsent(a.getTask().getId(),id->new ArrayList<>()).add(a.getMember().getId());
        return new Context(found,team,assigned,asOf,now);
    }
    public InsightsData.Overview overview(long projectId,long userId){
        var c=load(projectId,userId);var facts=risks.read(projectId,c.tasks().stream().map(Task::getId).toList());
        long total=0,done=0,overdue=0,open=0,unassigned=0,cancelled=0,unknown=0;
        var day=c.asOf().atZoneSameInstant(TaskRisk.ZONE).toLocalDate();
        for(var task:c.tasks()){
            if(task.getStatus()==TaskStatus.CANCELLED){cancelled++;continue;}
            total++;boolean active=task.getStatus()!=TaskStatus.DONE;
            if(!active)done++;
            if(active&&task.getDueDate()!=null&&task.getDueDate().isBefore(day))overdue++;
            if(active&&c.assigned().getOrDefault(task.getId(),List.of()).isEmpty())unassigned++;
            var f=facts.getOrDefault(task.getId(),TaskRiskReader.Facts.EMPTY);
            var risk=TaskRisk.evaluate(task.getStatus(),task.getStartDate(),task.getDueDate(),f.total(),f.completed(),f.open(),c.asOf(),c.now());
            if(risk.hasOpenIssue())open++;
            if(risk.status()==TaskRisk.Status.INSUFFICIENT_DATA)unknown++;
        }
        return new InsightsData.Overview(total,done,overdue,open,unassigned,cancelled,unknown,c.asOf(),c.now());
    }
    public InsightsData.Workload workload(long projectId,long userId){
        var c=load(projectId,userId);var amounts=new HashMap<Long,BigDecimal>();var counts=new HashMap<Long,Long>();
        BigDecimal total=BigDecimal.ZERO,unassigned=BigDecimal.ZERO;
        for(var task:c.tasks()){
            if(task.getStatus()==TaskStatus.DONE||task.getStatus()==TaskStatus.CANCELLED)continue;
            var weight=BigDecimal.valueOf(switch(task.getSize()){case S->2;case M->4;case L->8;case XL->16;});
            total=total.add(weight);var ids=c.assigned().getOrDefault(task.getId(),List.of());
            if(ids.isEmpty()){unassigned=unassigned.add(weight);continue;}
            var share=weight.divide(BigDecimal.valueOf(ids.size()),MathContext.DECIMAL128);
            for(long id:ids){amounts.merge(id,share,BigDecimal::add);counts.merge(id,1L,Long::sum);}
        }
        final var denominator=total;
        var team=c.members().stream().map(m->{var amount=amounts.getOrDefault(m.getId(),BigDecimal.ZERO);
            return new InsightsData.MemberWorkload(m.getId(),m.getUser().getNickname(),counts.getOrDefault(m.getId(),0L),amount.setScale(2,RoundingMode.HALF_UP),percent(amount,denominator));}).toList();
        return new InsightsData.Workload(total,unassigned,percent(unassigned,total),team,c.asOf(),c.now());
    }
    private static BigDecimal percent(BigDecimal amount,BigDecimal total){return total.signum()==0?null:amount.multiply(BigDecimal.valueOf(100)).divide(total,2,RoundingMode.HALF_UP);}

}
