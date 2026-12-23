package lane.marrow.rent;

import java.time.LocalDate;
import java.util.List;

/** What a member owes: invoices whose due day has passed. */
public class Arrears {

    public long owedPence(List<Invoice> invoices, LocalDate today) {
        long owed = 0;
        for (Invoice invoice : invoices) {
            if (invoice.due().isBefore(today)) {
                owed += invoice.pence();
            }
        }
        return owed;
    }
}
