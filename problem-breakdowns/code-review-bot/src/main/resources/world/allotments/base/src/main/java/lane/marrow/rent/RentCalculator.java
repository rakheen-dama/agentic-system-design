package lane.marrow.rent;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import lane.marrow.plot.Plot;
import lane.marrow.season.Season;

/** Rent is charged by the day, from the day a member takes the plot. */
public class RentCalculator {

    private final Tariff tariff;

    public RentCalculator(Tariff tariff) {
        this.tariff = tariff;
    }

    public long duePence(Plot plot, Season season, LocalDate takenOn) {
        LocalDate from = takenOn.isAfter(season.start()) ? takenOn : season.start();
        long days = ChronoUnit.DAYS.between(from, season.end());
        return Math.max(0, days) * tariff.pencePerDay(plot);
    }
}
