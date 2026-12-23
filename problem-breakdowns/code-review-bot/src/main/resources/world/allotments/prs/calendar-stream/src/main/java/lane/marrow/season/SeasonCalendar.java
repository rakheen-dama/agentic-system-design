package lane.marrow.season;

/** The noticeboard's calendar: which days the gate is unlocked. */
public class SeasonCalendar {

    private final Season season;

    public SeasonCalendar(Season season) {
        this.season = season;
    }

    public int openDays() {
        return (int) season.start().datesUntil(season.end()).count();
    }
}
