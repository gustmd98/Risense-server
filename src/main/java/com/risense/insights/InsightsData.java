package com.risense.insights;
import java.time.OffsetDateTime;
public final class InsightsData {
    public record Overview(long totalTasks,long completedTasks,long overdueTasks,long openIssueTasks,long unassignedTasks,
            long cancelledTasks,long riskUnassessableTasks,OffsetDateTime asOf,OffsetDateTime calculatedAt) {}
    private InsightsData(){}
}
