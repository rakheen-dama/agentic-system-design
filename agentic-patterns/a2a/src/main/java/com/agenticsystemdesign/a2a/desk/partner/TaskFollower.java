package com.agenticsystemdesign.a2a.desk.partner;

import com.agenticsystemdesign.a2a.desk.partner.Reply.Failed;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Finished;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Lost;
import com.agenticsystemdesign.a2a.desk.partner.Reply.NoConnection;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Refused;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Seen;
import com.agenticsystemdesign.a2a.run.Run;
import java.time.Duration;
import java.util.Map;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;

/** Follows one order to an ending the hall can stand behind. One instance per order. */
public final class TaskFollower {

    private static final int MOST_LOSSES = 5; // in a row, without hearing of the task
    private static final Duration LONGEST_WAIT = Duration.ofSeconds(4);

    private final Partner partner;
    private final Message order;
    private final Run run;
    private Duration nextWait;

    /** Whether any send so far may have been acted on. Read in one place only: {@link #withoutRecord}. */
    private boolean mayHaveStarted;
    private String taskId;

    /** @param order built once: every send is this object, with this message id */
    public TaskFollower(Partner partner, Message order, Run run) {
        this(partner, order, run, Duration.ofMillis(500));
    }

    TaskFollower(Partner partner, Message order, Run run, Duration firstWait) {
        this.partner = partner;
        this.order = order;
        this.run = run;
        this.nextWait = firstWait;
    }

    public Outcome follow() {
        for (int losses = 0; losses < MOST_LOSSES && partner.timeLeft().isPositive(); pause()) {
            switch (taskId == null ? send() : subscribe()) {
                case Seen(Task task) when task.status().state().isFinal() -> {
                    return new Outcome.Settled(task, "");
                }
                case Seen(Task task) when task.status().state().isInterrupted() -> { // we have no way to answer
                    taskId = task.id();
                    return stop("it asked: " + A2aPartner.words(task.status().message()));
                }
                case Seen(Task task) -> { // the stream ended before the task did
                    taskId = task.id();
                    losses++;
                }
                case Lost(String why, Task last) -> {
                    losses = last == null ? losses + 1 : 0;
                    taskId = last == null ? taskId : last.id();
                    if (taskId == null && !partner.recognisesRepeats()) {
                        return withoutRecord(why); // sending again could be a second order
                    }
                }
                case NoConnection() -> losses++;
                case Finished() -> {
                    return read("it has finished");
                }
                case Refused(String why) -> {
                    return withoutRecord(why);
                }
                case Failed(String why) -> {
                    return withoutRecord(why);
                }
            }
        }
        return stop("no answer in time");
    }

    /** Every send may have been acted on, unless the answer proves that this one wasn't. */
    private Reply send() {
        boolean before = mayHaveStarted;
        mayHaveStarted = true;
        run.record("SEND", Map.of("messageId", order.messageId()));
        Reply reply = heard(partner.send(order));
        if (reply instanceof NoConnection || reply instanceof Refused) {
            mayHaveStarted = before; // it says nothing about an earlier send
        }
        return reply;
    }

    private Reply subscribe() {
        run.record("SUBSCRIBE", Map.of("taskId", PartnerText.shown(taskId)));
        return heard(partner.subscribe(taskId));
    }

    /** Cancels. The outcome is what the partner says about the task then, or unknown. */
    private Outcome stop(String why) {
        if (taskId == null) {
            return withoutRecord(why);
        }
        run.record("CANCEL", Map.of("taskId", PartnerText.shown(taskId)));
        return switch (heard(partner.cancel(taskId))) {
            case Seen(Task task) when task.status().state().isFinal() -> new Outcome.Settled(task, why);
            case Finished() -> read(why); // it ended first
            default -> withoutRecord(why);
        };
    }

    private Outcome read(String why) {
        return heard(partner.get(taskId)) instanceof Seen(Task task) && task.status().state().isFinal()
                ? new Outcome.Settled(task, "") : withoutRecord(why);
    }

    /** The only way to an ending without the partner's record, and so the only place that may say "nothing started". */
    private Outcome withoutRecord(String why) {
        return mayHaveStarted ? new Outcome.Unknown(taskId, why) : new Outcome.NotStarted(why);
    }

    /** Half a second, then twice as long each time, and never past the order's limit. */
    private void pause() {
        Duration left = partner.timeLeft();
        try {
            Thread.sleep(nextWait.compareTo(left) < 0 ? nextWait : left.isPositive() ? left : Duration.ZERO);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the next call comes back at once, as lost
        }
        Duration doubled = nextWait.multipliedBy(2);
        nextWait = doubled.compareTo(LONGEST_WAIT) < 0 ? doubled : LONGEST_WAIT;
    }

    private Reply heard(Reply reply) {
        switch (reply) {
            case Seen _ -> { } // its events are in the trace already
            case NoConnection() -> run.record("NO_CONNECTION", Map.of());
            case Finished() -> run.record("FINISHED", Map.of());
            case Refused(String why) -> run.record("REFUSED", Map.of("why", why));
            case Failed(String why) -> run.record("FAILED", Map.of("why", why));
            case Lost(String why, Task _) -> run.record("LOST", Map.of("why", why));
        }
        return reply;
    }
}
