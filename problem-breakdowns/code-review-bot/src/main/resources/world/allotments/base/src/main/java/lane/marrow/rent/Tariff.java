package lane.marrow.rent;

import lane.marrow.plot.Plot;

/** Pence per day for a plot. */
public interface Tariff {

    long pencePerDay(Plot plot);
}
