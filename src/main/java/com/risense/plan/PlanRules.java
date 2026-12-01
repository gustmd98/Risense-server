package com.risense.plan;

import static com.risense.plan.PlanData.*;
import com.risense.domain.task.TaskStatus;
import java.time.LocalDate;
import java.util.*;

/** Deterministic rules. Completion never implies a recorded actual start date. */
public final class PlanRules {
    private PlanRules() {}
    public record Review(List<Finding> errors, List<Finding> warnings) {}
    public static Review review(Snapshot draft) {
        var errors=new ArrayList<Finding>(); var warnings=new ArrayList<Finding>();
        var byId=tasks(draft); var approved=new HashSet<Long>();draft.members().forEach(m->approved.add(m.memberId()));
        if(draft.tasks().stream().noneMatch(t->!t.cancelled()))
            errors.add(finding("NO_ACTIVE_TASKS","ERROR",null,List.of(),"계획할 작업이 없습니다","취소되지 않은 작업이 하나 이상 필요합니다.","작업을 추가해주세요."));
        for(var task:draft.tasks()) {
            if(task.cancelled())continue;
            if(task.startDate()==null || task.dueDate()==null)
                errors.add(finding("MISSING_DATES","ERROR",task,List.of(),"작업 날짜 누락","시작일과 마감일을 모두 정해야 합니다.","작업 일정을 설정해주세요."));
            if(task.startDate()!=null && task.dueDate()!=null && task.startDate().isAfter(task.dueDate()))
                errors.add(finding("INVALID_DATES","ERROR",task,List.of(),"작업 날짜 역전","시작일이 마감일보다 늦습니다.","작업 일정을 수정해주세요."));
            if(task.dueDate()!=null && task.dueDate().isAfter(draft.deadline()))
                errors.add(finding("AFTER_PROJECT_DEADLINE","ERROR",task,List.of(),"프로젝트 제출일 초과","작업이 프로젝트 제출일 이후에 끝납니다.","작업 또는 프로젝트 제출일을 조정해주세요."));
            if(task.assigneeMemberIds().isEmpty())
                warnings.add(finding("UNASSIGNED","WARNING",task,List.of(),"담당자 미정","이 작업을 맡을 팀원이 없습니다.","담당자를 정하거나 경고를 확인하고 확정해주세요."));
            if(task.assigneeMemberIds().stream().anyMatch(id->!approved.contains(id)))
                errors.add(finding("INVALID_ASSIGNEE","ERROR",task,List.of(),"담당자 확인 필요","승인되지 않은 팀원이 담당자로 연결돼 있습니다.","담당자를 수정해주세요."));
            for(long id:task.prerequisiteIds()) {
                var prerequisite=byId.get(id);
                if(prerequisite==null || id==task.taskId()) {
                    errors.add(finding("INVALID_PREREQUISITE","ERROR",task,List.of(id),"선행 관계 확인 필요","선행 작업이 없거나 자기 자신입니다.","선행 관계를 수정해주세요."));continue;
                }
                if(prerequisite.cancelled())
                    warnings.add(finding("CANCELLED_PREREQUISITE","WARNING",task,List.of(id),"취소된 선행 작업","취소된 작업이 선행 작업으로 남아 있습니다.","선행 관계를 확인해주세요."));
                else if(task.startDate()!=null && prerequisite.dueDate()!=null && !prerequisite.dueDate().isBefore(task.startDate()))
                    warnings.add(finding("PREREQUISITE_DATE_CONFLICT","WARNING",task,List.of(id),"선행 일정 확인 필요","선행 마감이 후속 시작일과 같거나 늦습니다. 하루 단위 일정으로 순서를 확정할 수 없습니다.","작업 간 일정을 확인해주세요."));
            }
        }
        if(hasCycle(draft))errors.add(finding("DEPENDENCY_CYCLE","ERROR",null,List.of(),"순환 선행 관계","작업 간 선행 관계가 순환합니다.","선행 관계를 수정해주세요."));
        return new Review(List.copyOf(errors),List.copyOf(warnings));
    }
    private static boolean hasCycle(Snapshot draft) {
        var byId=tasks(draft);var degrees=new HashMap<Long,Integer>();byId.keySet().forEach(id->degrees.put(id,0));
        for(var task:draft.tasks())for(long id:task.prerequisiteIds())if(byId.containsKey(id))degrees.merge(id,1,Integer::sum);
        var queue=new ArrayDeque<Long>();degrees.forEach((id,n)->{if(n==0)queue.add(id);});int count=0;
        while(!queue.isEmpty()){long id=queue.remove();count++;for(long next:byId.get(id).prerequisiteIds())
            if(degrees.containsKey(next) && degrees.merge(next,-1,Integer::sum)==0)queue.add(next);}
        return count!=byId.size();
    }
    public static List<Finding> diagnose(Snapshot confirmed, Current current, LocalDate date) {
        if(confirmed==null)return List.of(finding("NO_CONFIRMED_PLAN","INFO",null,List.of(),"확정 계획 없음","계획을 확정하면 기준 일정에 따른 진단을 확인할 수 있습니다.","계획을 점검하고 확정해주세요."));
        var alerts=new ArrayList<Finding>();
        for(var task:confirmed.tasks()) {
            if(task.cancelled())continue;
            var actual=current.actual().get(task.taskId());
            if(actual==null || actual.status()==TaskStatus.CANCELLED) {
                alerts.add(finding("PLANNED_TASK_CANCELLED","WARNING",task,List.of(),"확정 작업 변경 확인","확정 계획의 작업이 현재 없거나 취소됐습니다.","변경 내용을 확인하고 필요하면 재확정해주세요."));continue;
            }
            if(actual.status()==TaskStatus.DONE)continue;
            if(task.startDate()!=null && task.startDate().isBefore(date) && actual.status()==TaskStatus.TODO && actual.progress()==0)
                alerts.add(finding("START_CHECK_REQUIRED","WARNING",task,List.of(),"시작 확인 필요","확정 시작일이 지났고 작업은 시작 전 상태입니다. 실제 착수 여부는 확인이 필요합니다.","실제 진행 상태와 하위 작업을 확인해주세요."));
            if(task.dueDate()!=null && task.dueDate().isBefore(date))
                alerts.add(finding("OVERDUE","WARNING",task,List.of(),"확정 일정 지연","확정 마감일이 지났지만 작업이 완료되지 않았습니다.","남은 작업을 확인하고 필요하면 계획 변경을 협의해주세요."));
            if(task.startDate()!=null && !task.startDate().isAfter(date)) {
                var blocking=task.prerequisiteIds().stream().filter(id->{var state=current.actual().get(id);return state==null || state.status()!=TaskStatus.DONE;}).toList();
                if(!blocking.isEmpty())alerts.add(finding("PREDECESSOR_INCOMPLETE","WARNING",task,blocking,"후속 작업 영향","확정 시작일이 됐지만 먼저 끝내야 할 작업이 완료되지 않았습니다.","선행 작업의 완료 여부와 후속 작업 진행 가능 여부를 확인해주세요."));
            }
        }
        return List.copyOf(alerts);
    }
    public static Changes changes(Snapshot before,Snapshot after,int from,Integer to) {
        var projectFields=new ArrayList<String>();
        if(before!=null){if(!Objects.equals(before.projectTitle(),after.projectTitle()))projectFields.add("projectTitle");
            if(!Objects.equals(before.deadline(),after.deadline()))projectFields.add("deadline");
            if(!Objects.equals(before.members(),after.members()))projectFields.add("members");}
        var old=before==null?Map.<Long,Task>of():tasks(before);var next=tasks(after);var ids=new TreeSet<Long>(old.keySet());ids.addAll(next.keySet());
        var changed=new ArrayList<TaskChange>();
        for(long id:ids){var a=old.get(id);var b=next.get(id);if(Objects.equals(a,b))continue;
            var fields=new ArrayList<String>();
            if(a!=null && b!=null){
                if(!Objects.equals(a.title(),b.title()))fields.add("title");if(!Objects.equals(a.size(),b.size()))fields.add("size");
                if(!Objects.equals(a.startDate(),b.startDate()))fields.add("startDate");if(!Objects.equals(a.dueDate(),b.dueDate()))fields.add("dueDate");
                if(a.sortOrder()!=b.sortOrder())fields.add("sortOrder");if(a.cancelled()!=b.cancelled())fields.add("cancelled");
                if(!a.assigneeMemberIds().equals(b.assigneeMemberIds()))fields.add("assigneeMemberIds");
                if(!a.prerequisiteIds().equals(b.prerequisiteIds()))fields.add("prerequisiteIds");
            }
            changed.add(new TaskChange(id,a==null?"ADDED":b==null?"REMOVED":"MODIFIED",List.copyOf(fields),a,b));
        }
        return new Changes(from,to,List.copyOf(projectFields),List.copyOf(changed));
    }
    public static Map<Long,Task> tasks(Snapshot snapshot){var map=new LinkedHashMap<Long,Task>();snapshot.tasks().forEach(t->map.put(t.taskId(),t));return map;}
    private static Finding finding(String code,String severity,Task task,List<Long> related,String title,String message,String action) {
        return new Finding(code+":"+(task==null?"project":task.taskId())+(related.isEmpty()?"":":"+related.toString()),code,severity,
            task==null?null:task.taskId(),task==null?null:task.title(),related,title,message,action);
    }
}
