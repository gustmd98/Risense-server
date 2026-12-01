package com.risense.insights;
import java.time.OffsetDateTime;
public final class InsightsData {
    public record Overview(long totalTasks,long completedTasks,long overdueTasks,long openIssueTasks,long unassignedTasks,
            long cancelledTasks,long riskUnassessableTasks,OffsetDateTime asOf,OffsetDateTime calculatedAt) {}
    public record MemberWorkload(long memberId,String nickname,long assignedTaskCount,java.math.BigDecimal assignedWorkload,java.math.BigDecimal sharePercent) {}
    public record Workload(java.math.BigDecimal totalWorkload,java.math.BigDecimal unassignedWorkload,java.math.BigDecimal unassignedSharePercent,
            java.util.List<MemberWorkload> members,OffsetDateTime asOf,OffsetDateTime calculatedAt) {}
    private InsightsData(){}
}
