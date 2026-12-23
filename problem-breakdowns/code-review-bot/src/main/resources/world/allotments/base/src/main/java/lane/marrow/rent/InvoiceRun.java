package lane.marrow.rent;

import java.time.LocalDate;
import lane.marrow.plot.Plot;
import lane.marrow.season.Season;

/** Writes the invoices, also for plots taken after the season has closed. */
public class InvoiceRun {

    private static final int DAYS_TO_PAY = 30;

    private final RentCalculator rents;

    public InvoiceRun(RentCalculator rents) {
        this.rents = rents;
    }

    public Invoice invoice(Plot plot, Season season, LocalDate takenOn) {
        return new Invoice(plot.id(), rents.duePence(plot, season, takenOn), takenOn.plusDays(DAYS_TO_PAY));
    }
}
