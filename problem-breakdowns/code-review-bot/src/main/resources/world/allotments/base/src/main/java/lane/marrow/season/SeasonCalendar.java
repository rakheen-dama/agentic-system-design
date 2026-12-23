package lane.marrow.season;

import java.time.LocalDate;

/** The noticeboard's calendar: which days the gate is unlocked. */
public class SeasonCalendar {

    private final Season season;

    public SeasonCalendar(Season season) {
        this.season = season;
    }

    public int openDays() {
        int days = 0;
        for (LocalDate day = season.start(); !day.isAfter(season.end()); day = day.plusDays(1)) {
            if (season.contains(day)) {
                days++;
            }
        }
        return days;
    }
}
