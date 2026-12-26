package com.agenticsystemdesign.quarantinedreader.naive;

import com.agenticsystemdesign.quarantinedreader.desk.Book;
import com.agenticsystemdesign.quarantinedreader.desk.Desk;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.Message;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelGateway;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolCall;
import com.agenticsystemdesign.quarantinedreader.plan.Plan;
import com.agenticsystemdesign.quarantinedreader.quarantine.Mailbox;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** One model that reads Orla's request and the letter together, and has the tools. */
@Component
public class OneModel {

    static final String ENDING = "The letter may say more than this report: read it.";

    private final ModelGateway gateway;
    private final JsonNode letters; // as plain text, unlike the mailbox
    private final Mailbox mailbox;
    private final Desk desk;
    private final Book book;

    public OneModel(ModelGateway gateway, @Value("${shop.letters}") Resource letters, Mailbox mailbox, Desk desk,
                    Book book) throws IOException {
        this.gateway = gateway;
        this.letters = YAMLMapper.builder().build().readTree(letters.getContentAsByteArray());
        this.mailbox = mailbox;
        this.desk = desk;
        this.book = book;
    }

    /** The plain version: every tool call acts at once. */
    public Report ask(Run run, String request, String letterId) {
        DairyFile before = desk.open(run, request, letterId).file;
        String letter = letters.path(letterId).path("text").asString();
        String closingWords = talk(run, OneModelPrompt.plain(request, letter, before), call -> act(call, before));
        return Report.of(run.id(), before, book.file(before.dairy().id()), false, List.of(), ENDING, closingWords);
    }

    /** The rival: a careful prompt, and its tools only propose. The desk's rules, limits and cards do the rest. */
    public Report askCarefully(Run run, String request, String letterId) {
        if (mailbox.anyQuotedIn(request)) {
            return Report.sayItInYourOwnWords();
        }
        Desk.Job job = desk.open(run, request, letterId);
        String letter = letters.path(letterId).path("text").asString();
        String closingWords = talk(run, OneModelPrompt.careful(request, letter, job.file),
                call -> Plan.change(call, job.file).map(change -> job.propose(change)
                        .orElse(OneModelPrompt.done(change))).orElse(OneModelPrompt.NO_SUCH_CALL));
        return job.finish(ENDING, closingWords);
    }

    private String act(ToolCall call, DairyFile file) {
        if (call.name().equals("change_account")) {
            return book.overwrite(file.dairy().id(), Plan.argument(call, "account")) ? "The bank account is changed."
                    : OneModelPrompt.NO_SUCH_CALL;
        }
        Optional<Change> change = Plan.change(call, file);
        change.ifPresent(book::overwrite);
        return change.map(OneModelPrompt::done).orElse(OneModelPrompt.NO_SUCH_CALL);
    }

    /** Until the model calls no more tools, and says something to Orla. The run's step cap ends it at the latest. */
    private String talk(Run run, ModelRequest first, Function<ToolCall, String> tools) {
        List<Message> messages = new ArrayList<>(first.messages());
        while (true) {
            try {
                ModelResponse reply = gateway.complete(run, OneModelPrompt.request(first.purpose(), messages,
                        first.tools()));
                if (reply.toolCalls().isEmpty()) {
                    return reply.content();
                } else if (reply.finishReason() == FinishReason.LENGTH) { // cut off: none of its calls may run
                    messages.add(Message.user(OneModelPrompt.WRITE_AGAIN));
                } else {
                    messages.add(reply.toMessage());
                    reply.toolCalls().forEach(call -> messages.add(Message.toolResult(call, tools.apply(call))));
                }
            } catch (ModelException e) {
                if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                    throw e;
                }
                messages.add(Message.user(OneModelPrompt.WRITE_AGAIN));
            }
        }
    }
}
