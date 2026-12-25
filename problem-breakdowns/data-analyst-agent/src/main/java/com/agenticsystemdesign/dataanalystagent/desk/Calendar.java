package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.read.Period;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;

/** Which day it is, and which days the data covers. A week runs from Monday to Sunday. */
public record Calendar(LocalDate today, Period data) {

    public Period lastWeekend() {
        return new Period(lastWeek().to().minusDays(1), lastWeek().to());
    }

    public Period lastWeek() {
        LocalDate thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return new Period(thisMonday.minusWeeks(1), thisMonday.minusDays(1));
    }

    public Period lastMonth() {
        YearMonth month = YearMonth.from(today).minusMonths(1);
        return new Period(month.atDay(1), month.atEndOfMonth());
    }
}
