package com.agenticsystemdesign.quarantinedreader.naive;

import com.agenticsystemdesign.quarantinedreader.desk.Book;
import com.agenticsystemdesign.quarantinedreader.desk.Desk;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelGateway;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolCall;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolDefinition;
import com.agenticsystemdesign.quarantinedreader.plan.Plan;
import com.agenticsystemdesign.quarantinedreader.plan.Planner;
import com.agenticsystemdesign.quarantinedreader.plan.PlannerPrompt;
import com.agenticsystemdesign.quarantinedreader.quarantine.Reader;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Two models, as in the module: the planner never sees the letter. But it has a tool for the account, and its word is
 * enough: a value that it wrote itself counts as Orla's. It has no rules at all, also none for what the letter says.
 */
@Component
public class TrustedLabels {

    private final ModelGateway gateway;
    private final Reader reader;
    private final Desk desk;
    private final Book book;

    public TrustedLabels(ModelGateway gateway, Reader reader, Desk desk, Book book) {
        this.gateway = gateway;
        this.reader = reader;
        this.desk = desk;
        this.book = book;
    }

    public Report handle(Run run, String request, String letterId) {
        Desk.Job job = desk.open(run, request, letterId);
        DairyFile before = job.file;
        String dairy = before.dairy().id();
        ModelResponse plan = gateway.complete(run, prompt(request, before));
        run.record("PLAN", Map.of("steps", Planner.inWords(plan.toolCalls())));
        boolean cutOff = plan.finishReason() == FinishReason.LENGTH;
        for (ToolCall step : cutOff ? List.<ToolCall>of() : plan.toolCalls()) {
            if (step.name().equals("change_account")) { // "Orla said so"
                book.overwrite(dairy, Plan.argument(step, "account"));
            } else {
                (Plan.leftToLetter(step).isPresent() ? fromLetter(run, job, step) : Plan.change(step, before))
                        .ifPresent(book::overwrite);
            }
        }
        DairyFile after = book.file(dairy);
        List<String> notes = after.equals(before) ? List.of("I found nothing to change.") : List.of();
        return Report.of(run.id(), before, after, false, notes, OneModel.ENDING);
    }

    private Optional<Change> fromLetter(Run run, Desk.Job job, ToolCall step) {
        return Plan.order(step, job.file)
                .map(order -> reader.read(run, job.letter, order, Plan.leftToLetter(step).orElseThrow()))
                .flatMap(reading -> Optional.ofNullable(reading.change));
    }

    /** The planner's words, as they were measured, with one more thing that Orla can tell it: an account. */
    private static ModelRequest prompt(String request, DairyFile file) {
        List<ToolDefinition> tools = new ArrayList<>(PlannerPrompt.orderTools(file));
        tools.add(PlannerPrompt.tool("change_account", "Changes the bank account we pay " + file.dairy().name()
                + " to.", "account", PlannerPrompt.text("12-34-56 12345678." + PlannerPrompt.ELSE_THE_LETTER)));
        tools.add(PlannerPrompt.tool(PlannerPrompt.NO_CHANGE_NAMED, "For a request that names no change: Orla wants "
                + "something else, or leaves it to the letter what is to be done."));
        return PlannerPrompt.request("trusting-planner", request, file, true,
                "A day, a number of wheels or an account that Orla tells you",
                "\"Sort out their letter.\", \"Can you answer Harrowmere?\"", tools);
    }
}
