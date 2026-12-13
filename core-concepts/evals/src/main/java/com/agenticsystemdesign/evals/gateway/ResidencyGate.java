package com.agenticsystemdesign.evals.gateway;

import java.util.function.Consumer;

/**
 * One local model resident at a time, even under concurrent calls. A call {@link #enter}s for its model before its
 * request is sent and {@link #exit}s once the response is read (in a {@code finally}). Calls for the resident model
 * run side by side; a call for another model waits until none is in flight, then unloads the resident one and takes
 * its place, all under the gate's lock, so no call can start on either model during the switch. No fairness: a
 * steady stream of calls for the resident model keeps another waiting (a laptop's traffic doesn't do that).
 * Pure: the unload is a callback, so the rule can be tested without Ollama.
 *
 * @param <M> a local model
 */
public final class ResidencyGate<M> {

    private final Consumer<M> unload;
    private M resident;
    private int inFlight;

    public ResidencyGate(Consumer<M> unload) {
        this.unload = unload;
    }

    /** Makes {@code model} the resident one (unloading the other once it is idle) and counts this call in flight. */
    public synchronized void enter(M model) throws InterruptedException {
        while (resident != null && resident != model && inFlight > 0) {
            wait();
        }
        if (resident != null && resident != model) {
            unload.accept(resident);
        }
        resident = model;
        inFlight++;
    }

    /** This call's response is read: when it was the last in flight, a call waiting for another model can switch. */
    public synchronized void exit() {
        if (--inFlight == 0) {
            notifyAll();
        }
    }
}
