package com.risense.plan;

import static com.risense.plan.PlanData.*;
import com.risense.domain.task.TaskStatus;
import com.risense.domain.project.Project;
import jakarta.persistence.EntityManager;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class PlanStore {
    private final JdbcTemplate db;
    private final EntityManager em;
    private final ObjectMapper json;
    public PlanStore(JdbcTemplate db,EntityManager em,ObjectMapper json){this.db=db;this.em=em;this.json=json;}
    public Current current(Project project) {
        em.flush();
        var members=db.query("""
            SELECT m.id,m.role,u.nickname FROM project_members m JOIN users u ON u.id=m.user_id
            WHERE m.project_id=? AND m.join_status='APPROVED' ORDER BY m.id
            """,(rs,n)->new Member(rs.getLong("id"),rs.getString("nickname"),rs.getString("role")),project.getId());
        var actual=new LinkedHashMap<Long,Actual>();
        var tasks=db.query("""
            SELECT t.*,
              ARRAY(SELECT a.member_id FROM task_assignees a WHERE a.task_id=t.id ORDER BY a.member_id) AS assignee_ids,
              ARRAY(SELECT p.prerequisite_task_id FROM task_prerequisites p WHERE p.task_id=t.id ORDER BY p.prerequisite_task_id) AS prerequisite_ids
            FROM tasks t WHERE t.project_id=? ORDER BY t.id
            """,(rs,n)->{
                long id=rs.getLong("id");var status=TaskStatus.valueOf(rs.getString("status"));
                actual.put(id,new Actual(status,rs.getInt("progress"),rs.getObject("completed_at",OffsetDateTime.class)));
                return new Task(id,rs.getString("title"),rs.getString("size"),rs.getObject("start_date",LocalDate.class),
                    rs.getObject("due_date",LocalDate.class),rs.getInt("sort_order"),status==TaskStatus.CANCELLED,
                    ids(rs,"assignee_ids"),ids(rs,"prerequisite_ids"));
            },project.getId());
        return new Current(new Snapshot(project.getId(),project.getTitle(),project.getDeadline(),members,tasks),Map.copyOf(actual));
    }
    public String hash(Snapshot snapshot) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
            .digest(json.writeValueAsString(snapshot).getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public Version latest(long projectId) {
        return db.query("SELECT * FROM project_plan_versions WHERE project_id=? ORDER BY version DESC LIMIT 1",
            this::version,projectId).stream().findFirst().orElse(null);
    }
    public Version find(long projectId,int version) {
        return db.query("SELECT * FROM project_plan_versions WHERE project_id=? AND version=?",this::version,projectId,version)
            .stream().findFirst().orElse(null);
    }
    public List<VersionSummary> history(long projectId) {
        return db.query("SELECT version,confirmed_by,confirmed_by_name,confirmed_at,reason FROM project_plan_versions WHERE project_id=? ORDER BY version DESC",
            (rs,n)->new VersionSummary(rs.getInt("version"),rs.getLong("confirmed_by"),rs.getString("confirmed_by_name"),
                rs.getObject("confirmed_at",OffsetDateTime.class),rs.getString("reason")),projectId);
    }
    public Version insert(long projectId,int version,long actor,String nickname,OffsetDateTime now,String reason,
            String hash,Snapshot snapshot,List<Finding> warnings,List<String> acknowledgements) {
        return db.queryForObject("""
            INSERT INTO project_plan_versions(project_id,version,confirmed_by,confirmed_by_name,confirmed_at,reason,
                draft_hash,snapshot,warnings,acknowledged_warning_ids)
            VALUES(?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),CAST(? AS jsonb)) RETURNING *
            """,this::version,projectId,version,actor,nickname,now,reason,hash,json.writeValueAsString(snapshot),
                json.writeValueAsString(warnings),json.writeValueAsString(acknowledgements));
    }
    private Version version(ResultSet rs,int row) throws SQLException {
        return new Version(rs.getLong("id"),rs.getInt("version"),rs.getLong("confirmed_by"),rs.getString("confirmed_by_name"),
            rs.getObject("confirmed_at",OffsetDateTime.class),rs.getString("reason"),rs.getString("draft_hash"),
            json.readValue(rs.getString("snapshot"),Snapshot.class),Arrays.asList(json.readValue(rs.getString("warnings"),Finding[].class)),
            Arrays.asList(json.readValue(rs.getString("acknowledged_warning_ids"),String[].class)));
    }
    public static VersionSummary summary(Version version) {
        return version==null?null:new VersionSummary(version.version(),version.confirmedByMemberId(),version.confirmedByNickname(),version.confirmedAt(),version.reason());
    }
    private static List<Long> ids(ResultSet rs,String name) throws SQLException {
        var array=rs.getArray(name);if(array==null)return List.of();
        try{return Arrays.stream((Object[])array.getArray()).map(n->((Number)n).longValue()).toList();}
        finally{array.free();}
    }
}
