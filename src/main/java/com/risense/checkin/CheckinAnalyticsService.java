package com.risense.checkin;

import static com.risense.checkin.CheckinData.*;
import com.risense.api.error.ApiException;
import com.risense.project.ProjectAccess;
import com.risense.risk.TaskRisk;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CheckinAnalyticsService {
    private final ProjectAccess access;
    private final CheckinLifecycle lifecycle;
    private final CheckinStore store;
    private final Clock clock;
    private final NamedParameterJdbcTemplate sql;
    public CheckinAnalyticsService(ProjectAccess access,CheckinLifecycle lifecycle,CheckinStore store,Clock clock){
        this.access=access;this.lifecycle=lifecycle;this.store=store;this.clock=clock;this.sql=new NamedParameterJdbcTemplate(store.jdbc());
    }
    private void page(int limit,int max,Long cursor){if(limit<1||limit>max||(cursor!=null&&cursor<=0))throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_REQUEST","limit 또는 커서 범위를 확인해주세요.");}
    public CheckinAnalyticsData.Recent recent(long projectId,long userId,int limit){
        page(limit,10,null);var project=access.lockedProject(projectId);access.approvedMember(projectId,userId);lifecycle.beforeChange(projectId);
        var now=OffsetDateTime.now(clock);var asOf=TaskRisk.asOf(project.getClosedAt(),now);
        var rounds=store.jdbc().query("SELECT * FROM checkin_rounds WHERE project_id=? AND opens_at<=? ORDER BY scheduled_date DESC,id DESC LIMIT ?",CheckinStore.ROUND,projectId,asOf,limit);
        var byRound=new HashMap<Long,List<MemberStatus>>();
        if(!rounds.isEmpty()){
            var roundMap=new HashMap<Long,Round>();rounds.forEach(r->roundMap.put(r.id(),r));
            sql.query("""
                SELECT p.*,u.nickname,s.revision,s.is_late,s.submitted_at,s.updated_at,s.snapshot::text,s.plan_context::text,
                 (SELECT count(*) FROM checkin_targets t WHERE t.round_id=p.round_id AND t.member_id=p.member_id AND t.excluded_reason IS NULL) AS targets
                FROM checkin_participants p JOIN project_members m ON m.id=p.member_id JOIN users u ON u.id=m.user_id
                LEFT JOIN checkin_submissions s ON s.round_id=p.round_id AND s.member_id=p.member_id
                WHERE p.round_id IN (:ids) ORDER BY p.round_id,p.member_id
                """,Map.of("ids",rounds.stream().map(Round::id).toList()),rs->{
                    while(rs.next()){
                        long rid=rs.getLong("round_id");Submission submitted=rs.getObject("revision")==null?null:new Submission(rid,rs.getLong("revision"),rs.getBoolean("is_late"),CheckinStore.instant(rs,"submitted_at"),CheckinStore.instant(rs,"updated_at"),store.decodeTasks(rs.getString("snapshot")),store.decodePlan(rs.getString("plan_context")));
                        int count=rs.getInt("targets");String state=CheckinHistoryService.state(count,rs.getString("excluded_reason"),submitted,roundMap.get(rid),asOf.toInstant());
                        if(!state.equals("EXCLUDED"))byRound.computeIfAbsent(rid,id->new ArrayList<>()).add(new MemberStatus(rs.getLong("member_id"),rs.getString("nickname"),state,rs.getObject("departed_at")!=null,count,submitted));
                    }return null;
                });
        }
        var statuses=rounds.stream().map(r->{var team=byRound.getOrDefault(r.id(),List.of());return new Status(r,now.toInstant(),CheckinHistoryService.summary(team.stream().map(MemberStatus::status).toList()),List.copyOf(team));}).toList();
        var streaks=new HashMap<Long,Long>();var stopped=new HashSet<Long>();
        store.jdbc().query("""
            SELECT p.member_id,s.round_id AS submitted_round
            FROM checkin_participants p JOIN checkin_rounds r ON r.id=p.round_id
            LEFT JOIN checkin_submissions s ON s.round_id=p.round_id AND s.member_id=p.member_id
            WHERE r.project_id=? AND r.late_until_at<=? AND p.excluded_reason IS NULL
              AND EXISTS(SELECT 1 FROM checkin_targets t WHERE t.round_id=p.round_id AND t.member_id=p.member_id AND t.excluded_reason IS NULL)
            ORDER BY r.scheduled_date DESC,r.id DESC
            """,rs->{while(rs.next()){long id=rs.getLong("member_id");if(stopped.contains(id))continue;
                if(rs.getObject("submitted_round")!=null)stopped.add(id);else streaks.merge(id,1L,Long::sum);}return null;},projectId,asOf);
        var team=store.jdbc().query("""
            SELECT m.id,m.join_status,u.nickname FROM project_members m JOIN users u ON u.id=m.user_id
            WHERE m.project_id=? AND (m.join_status='APPROVED' OR EXISTS(SELECT 1 FROM checkin_participants p JOIN checkin_rounds r ON r.id=p.round_id WHERE p.member_id=m.id AND r.project_id=m.project_id)) ORDER BY m.id
            """,(rs,n)->new CheckinAnalyticsData.Streak(rs.getLong("id"),rs.getString("nickname"),!rs.getString("join_status").equals("APPROVED"),streaks.getOrDefault(rs.getLong("id"),0L)),projectId);
        return new CheckinAnalyticsData.Recent(statuses,team,asOf,now);
    }
    public CheckinAnalyticsData.TaskHistoryPage taskHistory(long projectId,long taskId,long userId,Long beforeRoundId,int limit){
        page(limit,100,beforeRoundId);var project=access.lockedProject(projectId);access.approvedMember(projectId,userId);
        if(!Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT EXISTS(SELECT 1 FROM tasks WHERE project_id=? AND id=?)",Boolean.class,projectId,taskId)))
            throw new ApiException(HttpStatus.NOT_FOUND,"TASK_NOT_FOUND","프로젝트 작업을 찾을 수 없습니다.");
        lifecycle.beforeChange(projectId);var asOf=TaskRisk.asOf(project.getClosedAt(),OffsetDateTime.now(clock));
        String match="[{\"taskId\":"+taskId+"}]";
        var found=store.jdbc().query("""
            SELECT r.* FROM checkin_rounds r WHERE r.project_id=? AND r.opens_at<=? AND r.id<?
              AND EXISTS(SELECT 1 FROM checkin_submissions s WHERE s.round_id=r.id AND s.snapshot @> CAST(? AS jsonb))
            ORDER BY r.id DESC LIMIT ?
            """,CheckinStore.ROUND,projectId,asOf,beforeRoundId==null?Long.MAX_VALUE:beforeRoundId,match,limit+1);
        var rounds=found.stream().limit(limit).toList();var grouped=new HashMap<Long,List<CheckinAnalyticsData.TaskSubmission>>();
        if(!rounds.isEmpty())sql.query("""
            SELECT s.*,s.snapshot::text AS snapshot_text,u.nickname FROM checkin_submissions s
            JOIN project_members m ON m.id=s.member_id JOIN users u ON u.id=m.user_id
            WHERE s.round_id IN (:ids) AND s.snapshot @> CAST(:match AS jsonb) ORDER BY s.round_id DESC,s.member_id
            """,Map.of("ids",rounds.stream().map(Round::id).toList(),"match",match),rs->{
                while(rs.next()){
                    var snapshot=store.decodeTasks(rs.getString("snapshot_text")).stream().filter(t->t.taskId()==taskId).findFirst().orElseThrow();
                    grouped.computeIfAbsent(rs.getLong("round_id"),id->new ArrayList<>()).add(new CheckinAnalyticsData.TaskSubmission(rs.getLong("member_id"),rs.getString("nickname"),rs.getBoolean("is_late"),CheckinStore.instant(rs,"submitted_at"),CheckinStore.instant(rs,"updated_at"),rs.getLong("revision"),snapshot,store.decodePlan(rs.getString("plan_context"))));
                }return null;
            });
        return new CheckinAnalyticsData.TaskHistoryPage(rounds.stream().map(r->new CheckinAnalyticsData.TaskRound(r,List.copyOf(grouped.getOrDefault(r.id(),List.of())))).toList(),found.size()>limit?rounds.getLast().id():null);
    }

}
