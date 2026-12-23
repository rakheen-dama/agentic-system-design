package lane.marrow.rent;

/** The line printed on a receipt. */
public class Receipt {

    public String line(Invoice invoice) {
        return "Plot " + invoice.plotId() + ": £" + invoice.pence() / 100 + "."
                + String.format("%02d", invoice.pence() % 100);
    }
}
