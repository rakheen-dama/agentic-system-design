package lane.marrow.rent;

/** The line printed on a receipt. */
public class Receipt {

    private static final String LABEL = "Plot ";

    public String line(Invoice invoice) {
        return LABEL + invoice.plotId() + ": £" + invoice.pence() / 100 + "."
                + String.format("%02d", invoice.pence() % 100);
    }
}
