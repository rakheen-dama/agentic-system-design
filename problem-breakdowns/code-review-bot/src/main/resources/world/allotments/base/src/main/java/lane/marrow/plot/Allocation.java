package lane.marrow.plot;

import lane.marrow.member.Member;
import lane.marrow.waiting.WaitingList;

/** Offers a free plot to whoever has waited longest. */
public class Allocation {

    private final PlotRegister plots;
    private final WaitingList waiting;

    public Allocation(PlotRegister plots, WaitingList waiting) {
        this.plots = plots;
        this.waiting = waiting;
    }

    public String offer(String plotId) {
        Plot plot = plots.find(plotId);
        if (plot == null) {
            return "No plot " + plotId;
        }
        Member member = waiting.next();
        return member == null ? "Nobody is waiting" : "Plot " + plot.id() + " offered to " + member.name();
    }
}
