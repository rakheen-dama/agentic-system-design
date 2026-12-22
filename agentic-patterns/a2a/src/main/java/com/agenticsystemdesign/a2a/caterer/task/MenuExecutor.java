package com.agenticsystemdesign.a2a.caterer.task;

import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import com.agenticsystemdesign.a2a.caterer.kitchen.Course;
import com.agenticsystemdesign.a2a.caterer.kitchen.Kitchen;
import com.agenticsystemdesign.a2a.caterer.kitchen.MenuOrder;
import com.agenticsystemdesign.a2a.caterer.kitchen.MenuPlanner;
import com.agenticsystemdesign.a2a.caterer.kitchen.Offer;
import com.agenticsystemdesign.a2a.gateway.ModelException;
import com.agenticsystemdesign.a2a.run.LimitException;
import com.agenticsystemdesign.a2a.run.Run;
import com.agenticsystemdesign.a2a.run.Runs;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.a2aproject.sdk.server.agentexecution.AgentExecutor;
import org.a2aproject.sdk.server.agentexecution.RequestContext;
import org.a2aproject.sdk.server.events.EventQueue;
import org.a2aproject.sdk.server.tasks.AgentEmitter;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.TaskNotCancelableError;
import org.a2aproject.sdk.spec.TextPart;
import org.springframework.stereotype.Component;

/**
 * The agent's work, told as task states. Every path ends in a terminal state, and only a completed task holds a place.
 * The SDK changes a cancelled task's state, but doesn't stop a streamed task's code: that is done here.
 */
@Component
public class MenuExecutor implements AgentExecutor {

    /** Task to worker. Whoever removes the entry decides: the worker before it holds a place, or a cancel. */
    private final ConcurrentMap<String, Thread> running = new ConcurrentHashMap<>();
    private final Map<String, Run> runs = new ConcurrentHashMap<>();

    private final CatererHouse.Settings settings;
    private final MenuPlanner planner;
    private final Kitchen kitchen;
    private final Runs limits;
    private final TaskBook book;

    public MenuExecutor(CatererHouse.Settings settings, MenuPlanner planner, Kitchen kitchen, Runs limits,
                        TaskBook book) {
        this.settings = settings;
        this.planner = planner;
        this.kitchen = kitchen;
        this.limits = limits;
        this.book = book;
    }

    @Override
    public void execute(RequestContext context, AgentEmitter out) {
        String taskId = context.getTaskId();
        running.put(taskId, Thread.currentThread()); // before the first event: nobody can cancel what they can't see
        out.submit();
        MenuOrder order;
        List<Offer.Line> lines;
        try {
            order = MenuOrder.read(context.getMessage(), settings.today());
            lines = plan(taskId, order, out);
        } catch (IllegalArgumentException e) { // not an order
            end(taskId, () -> out.reject(text(out, e.getMessage())));
            return;
        } catch (ModelException | LimitException | IllegalStateException | InterruptedException
                 | EventQueue.EnqueueInterruptedException e) { // a cancel's interrupt can come in the middle of an emit
            end(taskId, () -> out.fail(text(out, "We couldn't plan this menu.")));
            return;
        }
        end(taskId, () -> {
            String caller = context.getCallContext().getUser().getUsername();
            Offer offer = new Offer(kitchen.hold(taskId, caller, order), order.date(), order.guests(), lines);
            out.addArtifact(List.of(new DataPart(offer.toMap(), null, "application/json")), null, "offer", null);
            out.complete(text(out, "Your menu is ready. We look forward to cooking for you."));
        });
    }

    /** The one decision: a worker that was cancelled meanwhile says nothing and holds nothing. */
    private void end(String taskId, Runnable lastWords) {
        if (running.remove(taskId, Thread.currentThread())) {
            lastWords.run();
        }
    }

    private List<Offer.Line> plan(String taskId, MenuOrder order, AgentEmitter out) throws InterruptedException {
        Run run = limits.start();
        runs.put(taskId, run);
        List<Offer.Line> lines = new ArrayList<>();
        for (Course course : Course.values()) {
            out.startWork(text(out, "Planning the " + course.word()));
            MenuPlanner.Choice choice = kitchen.checkStock(planner.plan(run, order, course), order.date());
            if (choice.dish().equals(choice.veganDish())) {
                lines.add(new Offer.Line(course, choice.dish(), order.guests()));
                continue;
            }
            lines.add(new Offer.Line(course, choice.dish(), order.guests() - order.vegans()));
            lines.add(new Offer.Line(course, choice.veganDish(), order.vegans()));
        }
        lines.removeIf(line -> line.portions() == 0);
        return lines;
    }

    /**
     * A cancel that comes too late must not change anything. While the worker is finishing, this returns without a word:
     * the SDK waits for the task's last event and answers "not cancelable". Throwing that error now, as the SDK's guide
     * does, would turn a task that holds a place into a failed one. But if the last event has already been handed out,
     * the SDK would wait for it for ever. It started to listen before it called us, so one look at the book settles it:
     * the error can't hurt a task that has ended.
     */
    @Override
    public void cancel(RequestContext context, AgentEmitter out) {
        Thread worker = running.remove(context.getTaskId());
        if (worker != null) {
            worker.interrupt(); // reaches the model call too
            out.cancel();
        } else if (book.get(context.getTaskId()).status().state().isFinal()) { // the SDK would wait for ever
            throw new TaskNotCancelableError();
        }
    }

    private static Message text(AgentEmitter out, String words) {
        return out.newAgentMessage(List.of(new TextPart(words)), null);
    }

    /** Model calls made for a task, for the kitchen's own view of its work. */
    public int modelCalls(String taskId) {
        Run run = runs.get(taskId);
        return run == null ? 0 : run.totals().calls();
    }

    /** For the demo: forgets what is finished, and stops what isn't. */
    public void clear() {
        List<Thread> workers = List.copyOf(running.values());
        running.clear();
        workers.forEach(Thread::interrupt);
        runs.clear();
    }
}
