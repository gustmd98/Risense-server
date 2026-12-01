package com.risense.risk;

import static org.assertj.core.api.Assertions.*;
import com.risense.domain.task.TaskStatus;
import java.time.*;
import org.junit.jupiter.api.Test;

class TaskRiskTest {
    final LocalDate start=LocalDate.of(2026,12,1), due=LocalDate.of(2026,12,10);
    OffsetDateTime at(String value){return OffsetDateTime.parse(value);}
    TaskRisk.Assessment score(String now,long total,long done){return TaskRisk.evaluate(TaskStatus.IN_PROGRESS,start,due,total,done,false,at(now),at(now));}
    @Test void continuousScheduleAndActualChildrenDriveScoreWithoutIssuePoints(){
        var a=score("2026-12-09T00:00:00+09:00",10,2);
        assertThat(a.score()).isEqualTo(60d);assertThat(a.level()).isEqualTo(TaskRisk.Level.CAUTION);
        var b=TaskRisk.evaluate(TaskStatus.BLOCKED,start,due,10,2,true,a.asOf(),a.calculatedAt());
        assertThat(b.score()).isEqualTo(a.score());assertThat(b.hasOpenIssue()).isTrue();
        assertThat(score("2026-12-09T00:00:00+09:00",10,5).score()).isEqualTo(30d);
    }
    @Test void startsAtZeroClampsAndIncludesWholeDueDay(){
        assertThat(score("2026-11-30T12:00:00+09:00",10,0).score()).isZero();
        assertThat(score("2026-12-01T00:00:00+09:00",10,0).score()).isZero();
        assertThat(score("2026-12-10T00:00:00+09:00",10,0).expectedProgress()).isEqualByComparingTo("90");
        assertThat(score("2026-12-11T00:00:00+09:00",10,9).score()).isEqualTo(10d);
        assertThat(score("2027-12-11T00:00:00+09:00",10,0).score()).isEqualTo(100d);
    }
    @Test void sameDayTaskHasTwentyFourHoursAndKoreanZoneIsExplicit(){
        var a=TaskRisk.evaluate(TaskStatus.TODO,start,start,0,0,false,at("2026-12-01T03:00:00Z"),at("2026-12-01T03:00:00Z"));
        assertThat(a.score()).isEqualTo(50d);assertThat(a.warnings()).contains("NO_SUBTASKS");
    }
    @Test void incompleteDatesNeverPretendSafeButTerminalStatesRemainDefined(){
        for(var date:new LocalDate[]{null,due.plusDays(1)}){
            var a=TaskRisk.evaluate(TaskStatus.TODO,date,due,0,0,false,at("2026-12-02T00:00:00Z"),at("2026-12-02T00:00:00Z"));
            assertThat(a.score()).isNull();assertThat(a.level()).isNull();assertThat(a.status()).isEqualTo(TaskRisk.Status.INSUFFICIENT_DATA);
        }
        var end=TaskRisk.evaluate(TaskStatus.DONE,null,null,0,0,true,at("2026-12-02T00:00:00Z"),at("2026-12-02T00:00:00Z"));
        assertThat(end.score()).isZero();assertThat(end.hasOpenIssue()).isTrue();
        assertThat(TaskRisk.evaluate(TaskStatus.CANCELLED,start,due,2,0,false,end.asOf(),end.calculatedAt()).score()).isNull();
    }
    @Test void gradesFollowRoundedIntegerBoundaries(){
        int[] values={24,25,49,50,69,70,84,85,100};
        TaskRisk.Level[] levels={TaskRisk.Level.SAFE,TaskRisk.Level.WATCH,TaskRisk.Level.WATCH,TaskRisk.Level.CAUTION,TaskRisk.Level.CAUTION,TaskRisk.Level.DANGER,TaskRisk.Level.DANGER,TaskRisk.Level.CRITICAL,TaskRisk.Level.CRITICAL};
        for(int i=0;i<values.length;i++)assertThat(score("2026-12-11T00:00:00+09:00",100,100-values[i]).level()).isEqualTo(levels[i]);
        assertThat(score("2026-12-11T00:00:00+09:00",200,151).score()).isEqualTo(25d);
    }
    @Test void exactFractionAtHalfBoundaryRoundsOnceWithoutIntermediateLoss(){
        var now=at("2026-12-01T07:52:48+09:00");
        var a=TaskRisk.evaluate(TaskStatus.IN_PROGRESS,start,start,12,1,false,now,now);
        assertThat(a.score()).isEqualTo(25d);assertThat(a.level()).isEqualTo(TaskRisk.Level.WATCH);
    }

}
