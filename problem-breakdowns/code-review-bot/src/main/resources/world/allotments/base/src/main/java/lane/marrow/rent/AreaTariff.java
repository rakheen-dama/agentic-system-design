package lane.marrow.rent;

import lane.marrow.plot.Plot;

/** Charges by area, in tenths of a penny per square metre, rounded up to a whole penny. */
public class AreaTariff implements Tariff {

    private final int tenthsPerSquareMetre;

    public AreaTariff(int tenthsPerSquareMetre) {
        this.tenthsPerSquareMetre = tenthsPerSquareMetre;
    }

    @Override
    public long pencePerDay(Plot plot) {
        return Math.ceilDiv(plot.squareMetres() * tenthsPerSquareMetre, 10);
    }
}
