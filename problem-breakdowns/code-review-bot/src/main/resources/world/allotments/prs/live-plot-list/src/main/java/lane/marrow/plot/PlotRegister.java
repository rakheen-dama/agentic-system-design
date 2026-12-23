package lane.marrow.plot;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Every plot on the lane. */
public class PlotRegister {

    private final Map<String, Plot> plots = new LinkedHashMap<>();

    public void add(Plot plot) {
        plots.put(plot.id(), plot);
    }

    /** Every plot, in the order they were added. */
    public Collection<Plot> all() {
        return Collections.unmodifiableCollection(plots.values());
    }

    /** The plot, or null if the lane has no such number. */
    public Plot find(String id) {
        return plots.get(id);
    }
}
