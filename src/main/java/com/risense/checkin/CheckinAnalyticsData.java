package com.risense.checkin;

import java.time.*;
import java.util.*;
public final class CheckinAnalyticsData {
    public record Streak(long memberId,String nickname,boolean departed,long consecutiveMissedCount) {}
    public record Recent(List<CheckinData.Status> rounds,List<Streak> members,OffsetDateTime asOf,OffsetDateTime calculatedAt) {}
    private CheckinAnalyticsData(){}
}
