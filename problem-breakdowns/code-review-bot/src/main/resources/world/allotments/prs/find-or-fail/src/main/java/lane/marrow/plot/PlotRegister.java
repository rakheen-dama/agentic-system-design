package lane.marrow.plot;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Every plot on the lane. */
public class PlotRegister {

    private final Map<String, Plot> plots = new LinkedHashMap<>();

    public void add(Plot plot) {
        plots.put(plot.id(), plot);
    }

    /** Every plot, in the order they were added. */
    public Collection<Plot> all() {
        return List.copyOf(plots.values());
    }

    /** The plot, never null. */
    public Plot find(String id) {
        Plot plot = plots.get(id);
        if (plot == null) {
            throw new NoSuchElementException("no plot " + id);
        }
        return plot;
    }
}
