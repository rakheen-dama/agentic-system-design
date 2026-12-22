package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Ending;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.UndoLedger;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Needs;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Catalogue;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Supplier;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.TemporalFailure;
import io.temporal.workflow.CancellationScope;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Books what the request needs, and undoes what doesn't stay. Every way a plan can end leads through
 * {@link #organise}'s last lines, and a crash leads back to where it was: Temporal replays this code against the plan's
 * history, so the ledger is the same one again, with the same keys.
 *
 * <p>Temporal's own {@code Saga} runs the undos too, but forgets how each one went. The report needs exactly that.
 */
public class PlanWorkflowImpl implements PlanWorkflow {

    private final PlanActivities reading = Workflow.newActivityStub(PlanActivities.class, RecoveryPolicy.READING);
    private final PlanActivities booking = Workflow.newActivityStub(PlanActivities.class, RecoveryPolicy.BOOKING);
    private final PlanActivities undoing = Workflow.newActivityStub(PlanActivities.class, RecoveryPolicy.UNDOING);

    private final PlanInput input;
    private final UndoLedger ledger;
    private final Spend spend;
    private final List<Needs> understood = new ArrayList<>();
    private Ending ending;
    private boolean closed;

    /** Runs before any query, so {@link #view} always finds a plan. */
    @WorkflowInit
    public PlanWorkflowImpl(PlanInput input) {
        this.input = input;
        this.ledger = new UndoLedger(Workflow.getInfo().getWorkflowId());
        this.spend = new Spend(input.limits());
    }

    @Override
    public void organise(PlanInput sameInput) {
        try {
            ending = bookEverything();
        } catch (TemporalFailure calledOff) { // request() and read() let nothing else through
            ending = Ending.CALLED_OFF;
        }
        if (CancellationScope.current().isCancelRequested()) {
            ending = Ending.CALLED_OFF; // it came in with the last answer. Only the report's reason and the undo order
        }                               // depend on this: the second look below would also catch it
        undo(ledger.toUndo(ending == Ending.COMPLETE));
        if (ending == Ending.COMPLETE && CancellationScope.current().isCancelRequested()) {
            ending = Ending.CALLED_OFF; // it came in while a silent supplier's entry was being undone
            undo(ledger.toUndo(false));
        }
        closed = true;
    }

    private Ending bookEverything() {
        for (Need need : Need.values()) {
            Needs needs = read(need);
            if (needs == null) {
                return Ending.ASSISTANT_UNAVAILABLE; // without it, code can't know who will do
            }
            for (Supplier supplier : Catalogue.meeting(need, needs.required(), input.request().people())) {
                if (!ledger.met(need)) {
                    request(need, supplier); // the first one, or the next after a no or no answer
                }
            }
            if (!ledger.met(need)) {
                return Ending.NOTHING_SUITS;
            }
        }
        return Ending.COMPLETE;
    }

    /** One supplier, one entry, one key. The undo is on record before the request is. */
    private void request(Need need, Supplier supplier) {
        Entry entry = ledger.register(need, supplier.id());
        try {
            ledger.answered(entry.key(), booking.book(entry, input.request()));
        } catch (ActivityFailure e) {
            if (e.getCause() instanceof CanceledFailure) {
                throw e;
            }
            // No answer to any try. The entry stays REQUESTED: it may be booked, so it will be undone.
        }
    }

    /** The only undo there is. It also runs when the plan itself was cancelled, and one that fails stops no other. */
    private void undo(List<Entry> lastFirst) {
        Workflow.newDetachedCancellationScope(() -> {
            for (Entry entry : lastFirst) {
                try {
                    ledger.undone(entry.key(), undoing.cancel(entry));
                } catch (ActivityFailure noAnswer) {
                    ledger.stuck(entry.key());
                }
            }
        }).run();
    }

    /** What the request needs, or null if we can't find out. A question lost with its worker is asked once more. */
    private Needs read(Need need) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            Optional<Spend.Slice> slice = spend.take();
            if (slice.isEmpty()) {
                return null;
            }
            try {
                Needs needs = reading.read(need, input.request(), slice.get());
                spend.settle(slice.get(), needs);
                if (needs.failed()) {
                    return null;
                }
                understood.add(needs);
                return needs;
            } catch (ActivityFailure e) {
                if (e.getCause() instanceof CanceledFailure) {
                    throw e;
                }
            }
        }
        return null;
    }

    @Override
    public PlanView view() {
        return new PlanView(closed ? ending.name() : "WORKING",
                closed ? ClosingReport.of(input.request(), ending, ledger.entries(), understood) : null,
                ledger.entries(), spend.calls(), spend.usd(), spend.trace());
    }
}
