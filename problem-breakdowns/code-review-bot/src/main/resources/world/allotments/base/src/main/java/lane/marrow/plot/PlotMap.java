package lane.marrow.plot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The map by the gate, biggest plots first. */
public class PlotMap {

    public List<Plot> biggestFirst(PlotRegister plots) {
        List<Plot> sorted = new ArrayList<>(plots.all());
        sorted.sort(Comparator.comparingInt(Plot::squareMetres).reversed());
        return sorted;
    }
}
