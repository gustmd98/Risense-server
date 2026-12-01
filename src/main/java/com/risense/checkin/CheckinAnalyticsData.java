package com.risense.checkin;

import java.time.*;
import java.util.*;
public final class CheckinAnalyticsData {
    public record Streak(long memberId,String nickname,boolean departed,long consecutiveMissedCount) {}
    public record Recent(List<CheckinData.Status> rounds,List<Streak> members,OffsetDateTime asOf,OffsetDateTime calculatedAt) {}
    public record TaskSubmission(long memberId,String nickname,boolean late,Instant submittedAt,Instant updatedAt,long revision,CheckinData.TaskSnapshot task,com.risense.plan.PlanData.Context plan) {}
    public record TaskRound(CheckinData.Round round,List<TaskSubmission> submissions) {}
    public record TaskHistoryPage(List<TaskRound> items,Long nextBeforeRoundId) {}
    private CheckinAnalyticsData(){}
}
