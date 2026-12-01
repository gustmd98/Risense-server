package com.risense.risk;

import com.risense.domain.task.TaskStatus;
import java.math.*;
import java.time.*;
import java.util.*;

/** Current-schedule shortfall, independent of confirmed-plan diagnostics. */
public final class TaskRisk {
    public static final ZoneId ZONE=ZoneId.of("Asia/Seoul");
    public static final String VERSION="task-risk-v1";
    private static final MathContext MC=MathContext.DECIMAL128;
    public enum Level { SAFE, WATCH, CAUTION, DANGER, CRITICAL }
    public enum Status { ASSESSED, COMPLETED, EXCLUDED, INSUFFICIENT_DATA }
    public record Reason(String code,String message,BigDecimal expectedProgress,BigDecimal actualProgress,BigDecimal shortfall) {}
    public record Assessment(Double score,Level level,Status status,BigDecimal expectedProgress,BigDecimal actualProgress,
            List<Reason> reasons,List<String> warnings,boolean hasOpenIssue,OffsetDateTime asOf,OffsetDateTime calculatedAt,String ruleVersion) {}
    public static OffsetDateTime asOf(OffsetDateTime closedAt,OffsetDateTime now){return closedAt==null?now:closedAt;}
    public static Assessment evaluate(TaskStatus state,LocalDate start,LocalDate due,long total,long completed,
            boolean issueOpen,OffsetDateTime asOf,OffsetDateTime calculatedAt) {
        boolean open=issueOpen||state==TaskStatus.BLOCKED;
        var warnings=new ArrayList<String>();var reasons=new ArrayList<Reason>();
        BigDecimal actual=total==0?BigDecimal.ZERO:BigDecimal.valueOf(completed).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(total),MC);
        if(open)reasons.add(new Reason("OPEN_ISSUE","해결되지 않은 이슈가 있습니다.",null,null,null));
        if(state==TaskStatus.CANCELLED)return result(null,null,Status.EXCLUDED,null,actual,reasons,warnings,open,asOf,calculatedAt);
        if(state==TaskStatus.DONE)return result(0d,Level.SAFE,Status.COMPLETED,null,actual,reasons,warnings,open,asOf,calculatedAt);
        if(total==0)warnings.add("NO_SUBTASKS");
        if(start==null)warnings.add("MISSING_START_DATE");
        if(due==null)warnings.add("MISSING_DUE_DATE");
        if(start!=null&&due!=null&&start.isAfter(due))warnings.add("INVALID_TASK_DATES");
        if(start==null||due==null||start.isAfter(due))return result(null,null,Status.INSUFFICIENT_DATA,null,actual,reasons,warnings,open,asOf,calculatedAt);
        Instant begin=start.atStartOfDay(ZONE).toInstant(),end=due.plusDays(1).atStartOfDay(ZONE).toInstant();
        long duration=Duration.between(begin,end).toMillis();
        long elapsed=Math.clamp(Duration.between(begin,asOf.toInstant()).toMillis(),0L,duration);
        BigDecimal expected=BigDecimal.valueOf(elapsed).multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(duration),MC);
        BigDecimal childDenominator=BigDecimal.valueOf(total==0?1:total);
        BigDecimal numerator=BigDecimal.valueOf(elapsed).multiply(childDenominator)
            .subtract(BigDecimal.valueOf(total==0?0:completed).multiply(BigDecimal.valueOf(duration)))
            .multiply(BigDecimal.valueOf(100)).max(BigDecimal.ZERO);
        BigDecimal denominator=BigDecimal.valueOf(duration).multiply(childDenominator);
        BigDecimal gap=numerator.divide(denominator,MC);
        int score=numerator.divide(denominator,0,RoundingMode.HALF_UP).intValue();
        if(gap.signum()>0)reasons.add(0,new Reason("SCHEDULE_SHORTFALL","현재 일정에서 기대되는 진행률보다 진행이 부족합니다.",display(expected),display(actual),display(gap)));
        return result((double)score,level(score),Status.ASSESSED,expected,actual,reasons,warnings,open,asOf,calculatedAt);
    }
    private static Level level(int score){return score<=24?Level.SAFE:score<=49?Level.WATCH:score<=69?Level.CAUTION:score<=84?Level.DANGER:Level.CRITICAL;}
    private static BigDecimal display(BigDecimal n){return n==null?null:n.setScale(2,RoundingMode.HALF_UP);}
    private static Assessment result(Double score,Level level,Status status,BigDecimal expected,BigDecimal actual,List<Reason> reasons,List<String>warnings,boolean open,OffsetDateTime asOf,OffsetDateTime now){
        return new Assessment(score,level,status,display(expected),display(actual),List.copyOf(reasons),List.copyOf(warnings),open,asOf,now,VERSION);
    }
    private TaskRisk(){}
}
