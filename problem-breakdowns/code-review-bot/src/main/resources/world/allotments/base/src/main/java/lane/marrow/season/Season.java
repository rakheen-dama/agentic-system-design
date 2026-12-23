package lane.marrow.season;

import java.time.LocalDate;
import java.time.Month;

/** One growing season. {@code end} is the first day after it. */
public record Season(LocalDate start, LocalDate end) {

    public static Season of(int year) {
        return new Season(LocalDate.of(year, Month.MARCH, 1), LocalDate.of(year, Month.NOVEMBER, 1));
    }

    public boolean contains(LocalDate day) {
        return !day.isBefore(start) && day.isBefore(end);
    }
}
