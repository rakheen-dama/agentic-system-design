package lane.marrow.rent;

import java.time.LocalDate;
import java.util.List;

/** What a member owes: invoices whose due day has passed. */
public class Arrears {

    public long owedPence(List<Invoice> invoices, LocalDate today) {
        return invoices.stream().filter(i -> today.isAfter(i.due())).mapToLong(Invoice::pence).sum();
    }
}
