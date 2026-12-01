package com.risense.risk;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class TaskRiskReader {
    public record Facts(long total,long completed,boolean open) { public static final Facts EMPTY=new Facts(0,0,false); }
    private final NamedParameterJdbcTemplate db;
    public TaskRiskReader(JdbcTemplate db){this.db=new NamedParameterJdbcTemplate(db);}
    public Map<Long,Facts> read(long projectId,List<Long> ids){
        if(ids.isEmpty())return Map.of();
        var result=new HashMap<Long,Facts>();
        db.query("""
            SELECT t.id,count(s.id) AS total,count(s.id) FILTER(WHERE s.completed) AS completed,
              coalesce(i.open,false) AS open
            FROM tasks t LEFT JOIN sub_tasks s ON s.task_id=t.id LEFT JOIN task_issues i ON i.task_id=t.id
            WHERE t.project_id=:project AND t.id IN (:ids) GROUP BY t.id,i.open
            """,Map.of("project",projectId,"ids",ids),rs->{while(rs.next())result.put(rs.getLong("id"),new Facts(rs.getLong("total"),rs.getLong("completed"),rs.getBoolean("open")));return result;});
        return result;
    }
}
