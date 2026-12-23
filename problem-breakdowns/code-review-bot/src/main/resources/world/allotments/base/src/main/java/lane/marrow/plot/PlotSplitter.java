package lane.marrow.plot;

/** Divides big plots into halves. The old number keeps one half; the other gets the number with a "b". */
public class PlotSplitter {

    private final PlotRegister plots;

    public PlotSplitter(PlotRegister plots) {
        this.plots = plots;
    }

    public void splitLargerThan(int squareMetres) {
        for (Plot plot : plots.all()) {
            if (plot.squareMetres() > squareMetres) {
                int half = plot.squareMetres() / 2;
                plots.add(new Plot(plot.id(), plot.squareMetres() - half));
                plots.add(new Plot(plot.id() + "b", half));
            }
        }
    }
}
