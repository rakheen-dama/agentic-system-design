package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelException;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Needs;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Organiser;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.NoAnswerException;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Suppliers;
import io.temporal.activity.Activity;
import io.temporal.failure.ApplicationFailure;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Decides nothing: {@link RecoveryPolicy} and the workflow do. A failure leaves here as a message and a kind, without
 * its cause: Temporal would write the whole chain, with whatever its messages hold, into the plan's history.
 */
@Component
public class PlanActivitiesImpl implements PlanActivities {

    private final Organiser organiser;
    private final Suppliers suppliers;

    public PlanActivitiesImpl(Organiser organiser, Suppliers suppliers) {
        this.organiser = organiser;
        this.suppliers = suppliers;
    }

    @Override
    public Needs read(Need need, PlanRequest request, Spend.Slice slice) {
        String planId = Activity.getExecutionContext().getInfo().getWorkflowId();
        try {
            return organiser.read(new Run(planId, slice.usd(), slice.calls()), need, request);
        } catch (ModelException goingDown) {
            throw ApplicationFailure.newFailure(goingDown.getMessage(), goingDown.kind().name());
        }
    }

    @Override
    public Answer book(Entry entry, PlanRequest request) {
        return answer(() -> suppliers.book(entry.key(), entry.supplier(), request.day(), request.people()));
    }

    @Override
    public Answer cancel(Entry entry) {
        return answer(() -> suppliers.cancel(entry.key(), entry.supplier()));
    }

    private static Answer answer(Supplier<Answer> call) {
        try {
            return call.get();
        } catch (NoAnswerException e) {
            throw ApplicationFailure.newFailure(e.getMessage(), "NO_ANSWER");
        }
    }
}
