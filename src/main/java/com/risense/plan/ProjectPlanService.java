package com.risense.plan;

import static com.risense.plan.PlanData.*;
import com.risense.api.error.ApiException;
import com.risense.domain.member.MemberRole;
import com.risense.domain.project.*;
import com.risense.project.ProjectAccess;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ProjectPlanService {
    private final ProjectAccess access;
    private final PlanStore store;
    private final Clock clock;
    public ProjectPlanService(ProjectAccess access,PlanStore store,Clock clock){this.access=access;this.store=store;this.clock=clock;}
    public Status status(long projectId,long userId) {
        var project=readable(projectId,userId);var current=store.current(project);var latest=store.latest(projectId);
        var hash=store.hash(current.snapshot());boolean dirty=latest!=null && !latest.draftHash().equals(hash);
        return new Status(latest==null?"DRAFT":dirty?"CHANGES_PENDING":"CONFIRMED",latest==null?0:latest.version(),dirty,
            hash,current.snapshot(),latest,PlanRules.changes(latest==null?null:latest.snapshot(),current.snapshot(),latest==null?0:latest.version(),null));
    }
    public Check check(long projectId,long userId) {
        var project=readable(projectId,userId);var actor=access.approvedMember(projectId,userId);
        var current=store.current(project);var latest=store.latest(projectId);var review=PlanRules.review(current.snapshot());
        var hash=store.hash(current.snapshot());boolean changed=latest==null || !latest.draftHash().equals(hash);
        boolean manager=actor.getRole()==MemberRole.LEADER || actor.getRole()==MemberRole.CO_LEADER;
        return new Check(hash,latest==null?0:latest.version(),manager && project.getStatus()==ProjectStatus.IN_PROGRESS && changed && review.errors().isEmpty(),review.errors(),review.warnings());
    }
    public Version confirm(long projectId,long userId,Confirm request) {
        var project=access.lockedProject(projectId);var actor=access.manager(projectId,userId);access.requireWritable(project);
        var current=store.current(project);var latest=store.latest(projectId);var hash=store.hash(current.snapshot());int previous=latest==null?0:latest.version();
        if(request.expectedLatestVersion()==null || request.expectedLatestVersion()!=previous || !hash.equals(request.expectedDraftHash()))
            throw error(HttpStatus.CONFLICT,"PLAN_VERSION_CONFLICT","계획 또는 확정 버전이 변경됐습니다. 다시 점검해주세요.");
        if(latest!=null && latest.draftHash().equals(hash))throw error(HttpStatus.CONFLICT,"PLAN_UNCHANGED","확정 계획과 다른 변경 사항이 없습니다.");
        String reason=request.reason()==null?null:request.reason().strip();
        if((previous>0 && (reason==null || reason.isEmpty())) || (reason!=null && reason.length()>1000))
            throw error(HttpStatus.BAD_REQUEST,"INVALID_PLAN_REASON","재확정 사유를 1~1000자로 입력해주세요.");
        var review=PlanRules.review(current.snapshot());
        if(!review.errors().isEmpty())throw error(HttpStatus.CONFLICT,"PLAN_HAS_ERRORS","계획 점검 오류를 수정한 뒤 확정해주세요.");
        var ids=review.warnings().stream().map(Finding::id).collect(java.util.stream.Collectors.toSet());
        var ack=request.acknowledgedWarningIds();
        if(ack==null || ack.stream().anyMatch(Objects::isNull) || ack.size()!=new HashSet<>(ack).size() || !ids.equals(new HashSet<>(ack)))
            throw error(HttpStatus.CONFLICT,"PLAN_WARNINGS_NOT_ACKNOWLEDGED","현재 점검 경고를 모두 확인해주세요.");
        if(previous==Integer.MAX_VALUE)throw error(HttpStatus.CONFLICT,"PLAN_VERSION_LIMIT","계획 버전 범위를 초과했습니다.");
        return store.insert(projectId,previous+1,actor.getId(),actor.getUser().getNickname(),OffsetDateTime.now(clock),reason,hash,
            current.snapshot(),review.warnings(),ack.stream().sorted().toList());
    }
    public List<VersionSummary> history(long projectId,long userId){readable(projectId,userId);return store.history(projectId);}
    public Version detail(long projectId,int version,long userId){readable(projectId,userId);return required(projectId,version);}
    public Changes changes(long projectId,int version,int compareTo,long userId) {
        readable(projectId,userId);if(compareTo<0)throw error(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","비교 버전은 0 이상이어야 합니다.");
        var next=required(projectId,version);var old=compareTo==0?null:required(projectId,compareTo);
        return PlanRules.changes(old==null?null:old.snapshot(),next.snapshot(),compareTo,version);
    }
    public Context context(long projectId,long userId) {
        var project=readable(projectId,userId);var current=store.current(project);var latest=store.latest(projectId);
        var at=project.getClosedAt()==null?OffsetDateTime.now(clock):project.getClosedAt();
        var date=at.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate();
        return new Context(latest==null?0:latest.version(),latest!=null && !latest.draftHash().equals(store.hash(current.snapshot())),at,
            PlanRules.diagnose(latest==null?null:latest.snapshot(),current,date));
    }
    public Comparison comparison(long projectId,long userId) {
        var project=readable(projectId,userId);var current=store.current(project);var latest=store.latest(projectId);
        var first=latest==null?null:required(projectId,1);
        var initial=first==null?Map.<Long,Task>of():PlanRules.tasks(first.snapshot());
        var last=latest==null?Map.<Long,Task>of():PlanRules.tasks(latest.snapshot());
        var actual=PlanRules.tasks(current.snapshot());var ids=new TreeSet<>(initial.keySet());ids.addAll(last.keySet());ids.addAll(actual.keySet());
        var tasks=new ArrayList<ComparisonTask>();
        for(long id:ids){var a=initial.get(id);var b=last.get(id);var c=actual.get(id);var state=current.actual().get(id);
            var completed=state==null?null:state.completedAt();
            tasks.add(new ComparisonTask(id,c!=null?c.title():b!=null?b.title():a.title(),a!=null&&!a.cancelled(),b!=null&&!b.cancelled(),
                a==null?null:a.startDate(),a==null?null:a.dueDate(),b==null?null:b.startDate(),b==null?null:b.dueDate(),
                c==null?null:c.startDate(),c==null?null:c.dueDate(),state==null?null:state.status(),completed,
                delta(a,completed),delta(b,completed)));
        }
        return new Comparison(latest!=null,latest!=null&&!latest.draftHash().equals(store.hash(current.snapshot())),
            PlanStore.summary(first),PlanStore.summary(latest),store.history(projectId),List.copyOf(tasks));
    }
    private static Long delta(Task task,OffsetDateTime completed){return task==null || task.cancelled() || task.dueDate()==null || completed==null?null:
        ChronoUnit.DAYS.between(task.dueDate(),completed.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate());}
    private Project readable(long projectId,long userId){var project=access.lockedProject(projectId);access.approvedMember(projectId,userId);return project;}
    private Version required(long projectId,int version){if(version<=0)throw error(HttpStatus.NOT_FOUND,"PLAN_NOT_FOUND","확정 계획을 찾을 수 없습니다.");
        var found=store.find(projectId,version);if(found==null)throw error(HttpStatus.NOT_FOUND,"PLAN_NOT_FOUND","확정 계획을 찾을 수 없습니다.");return found;}
    private static ApiException error(HttpStatus status,String code,String message){return new ApiException(status,code,message);}
}
