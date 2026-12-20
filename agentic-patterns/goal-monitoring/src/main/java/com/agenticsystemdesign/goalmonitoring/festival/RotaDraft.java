package com.agenticsystemdesign.goalmonitoring.festival;

/**
 * The world the agent changes: one run's own copy of the rota, and the only thing in a run that the agent's tools can
 * write to. Nobody outside the run sees it, which is why a whole turn can be undone.
 */
public final class RotaDraft {

    private Rota rota;

    public RotaDraft(Rota start) {
        rota = start;
    }

    public void assign(String shift, String volunteer) {
        rota = rota.with(shift, volunteer);
    }

    public void clear(String shift) {
        rota = rota.without(shift);
    }

    public Rota snapshot() {
        return rota;
    }

    public void restore(Rota earlier) {
        rota = earlier;
    }
}
