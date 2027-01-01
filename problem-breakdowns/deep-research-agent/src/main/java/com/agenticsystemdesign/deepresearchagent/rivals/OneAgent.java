package com.agenticsystemdesign.deepresearchagent.rivals;

import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.rivals.AnswerForm.Filled;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One agent with search and open. It words its searches, decides what to read, and when it has read enough.
 * The careful one is told who is an independent source, and gets five results a search: with ten, the small
 * model did worse.
 */
public final class OneAgent implements Rival {

    private static final int STEPS_FOR_A_QUESTION = 12;
    private static final int STEPS_FOR_EVERYTHING = 30;
    private static final int LONGEST_TALK = 20_000;

    private static final String LOOK = """
            You find things out for the town council of Hollinmere. Today is %s.
            Look for pages with search and open the ones that matter.%s
            When you have read enough, say so in one sentence; you will then be asked for the answer.""";

    private static final String CAREFULLY = """

            %s
            Look for those who found it out themselves, and for those who disagree or take something back.
            Pages that can answer it hold one of these words: %s.""";

    private static final String REPORTER =
            "You write a report for the town council of Hollinmere. Today is %s.\n";

    private static final String LOOK_FOR_EVERYTHING = """
            Look for pages with search and open the ones that matter. Look for everything that the council \
            should know. When you have read enough, say so in one sentence; you will then be asked for the \
            report.
            """;

    private static final String THESE_PAGES = "Use the pages below only: you have found and read them.\n";

    private final boolean careful;
    private final FrozenWeb web;
    private final ModelGateway gateway;

    public OneAgent(boolean careful, FrozenWeb web, ModelGateway gateway) {
        this.careful = careful;
        this.web = web;
        this.gateway = gateway;
    }

    @Override
    public Version version() {
        return careful ? Version.CAREFUL_AGENT : Version.ONE_AGENT;
    }

    // ── The loop ─────────────────────────────────────────────────────

    /**
     * The loop that everybody writes: it ends when the model stops calling. Or at a limit of ours: then the
     * model is told so, and whatever it answers afterwards is no answer of its own.
     */
    private Ended searchAndRead(String role, String asks, AgentTools tools, int mostSteps, Run run) {
        List<Message> talk = new ArrayList<>();
        talk.add(Message.system(role));
        talk.add(Message.user("Question: " + asks));
        int tokensRead = 0;
        for (int step = 0; ; step++) {
            String limit = step == mostSteps ? "its " + mostSteps + " steps are used up"
                    : tokensRead > LONGEST_TALK ? "it has read more than " + LONGEST_TALK + " tokens at once"
                    : "";
            if (!limit.isEmpty()) {
                talk.add(Message.user("You have no more searches. Answer now."));
            }
            try {
                ModelResponse reply = gateway.complete(run,
                        new ModelRequest("agent", talk, AgentTools.TOOLS, 500, null));
                boolean cutOff = reply.finishReason() == FinishReason.LENGTH && limit.isEmpty();
                if (cutOff && !reply.toolCalls().isEmpty()) { // half a call: none of this turn may run
                    talk.add(Message.user("That tool call could not be read. Try again."));
                    continue;
                }
                if (!limit.isEmpty() || reply.toolCalls().isEmpty()) {
                    return new Ended(reply.content(), cutOff && tools.opened().isEmpty()
                            ? "its turn was cut off before it had opened a page" : limit);
                }
                tokensRead = reply.usage().inputTokens();
                talk.add(reply.toMessage());
                reply.toolCalls().forEach(call -> talk.add(Message.toolResult(call, tools.use(call))));
            } catch (ModelException e) {
                if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                    throw e;
                }
                if (!limit.isEmpty()) {
                    return new Ended("", limit);
                }
                talk.add(Message.user("That tool call could not be read. Try again."));
            }
        }
    }

    /** @param limit which of our limits stopped it, or nothing if it stopped by itself */
    private record Ended(String lastWords, String limit) { }

    // ── One question ─────────────────────────────────────────────────

    @Override
    public Answer answer(Question question, Asked asked, Run run) {
        String whoCounts = Told.whoCounts(asked.since());
        AgentTools tools = new AgentTools(web.on(asked.on()), careful ? 5 : 10, run);
        Ended ended = searchAndRead(LOOK.formatted(Told.day(asked.on()), careful
                        ? CAREFULLY.formatted(whoCounts, String.join(", ", question.words())) : ""),
                question.text(), tools, STEPS_FOR_A_QUESTION, run);

        String rules = careful ? whoCounts + Told.whenTheyAgree() : "";
        ModelResponse reply = gateway.complete(run, new ModelRequest("answer", List.of(
                Message.system(THESE_PAGES + AnswerForm.asked(question.kind(), rules)),
                Message.user(Told.pages(tools.opened()) + "\n\nQuestion: " + question.text())),
                400, AnswerForm.of(question.kind())));
        Filled filled = AnswerForm.read(reply, question.kind());

        List<String> lines = how(tools, ended);
        lines.addAll(filled.lines());
        return ended.limit().isEmpty() ? new Answer(filled.says(), filled.sources(), filled.why(), lines)
                : new Answer(AnswerForm.STOPPED, 0, ended.limit(), lines);
    }

    // ── Everything that the town asks, without a list ────────────────

    @Override
    public Optional<Answer> answer(Asked asked, Run run) {
        String role = REPORTER.formatted(Told.day(asked.on()));
        String whoCounts = Told.whoCounts(asked.since());
        AgentTools tools = new AgentTools(web.on(asked.on()), 10, run);
        Ended ended = searchAndRead(role + LOOK_FOR_EVERYTHING + whoCounts, asked.asks(), tools,
                STEPS_FOR_EVERYTHING, run);

        ModelResponse reply = gateway.complete(run, new ModelRequest("report", List.of(
                Message.system(role + THESE_PAGES + whoCounts + "\n\nWrite the report in at most 300 words,"
                        + " for people who haven't read the pages."),
                Message.user(Told.pages(tools.opened()) + "\n\nQuestion: " + asked.asks())), 900, null));

        List<String> lines = how(tools, ended);
        lines.add("");
        reply.content().lines().forEach(line -> lines.addAll(Screen.fold(OneLine.of(line), "")));
        boolean cutOff = reply.finishReason() == FinishReason.LENGTH;
        if (cutOff) {
            lines.add("(cut off by a limit of ours)");
        }
        String says = cutOff || !ended.limit().isEmpty() ? AnswerForm.STOPPED
                : reply.content().isBlank() ? AnswerForm.NO_USABLE_REPLY : "REPORT";
        return Optional.of(new Answer(says, 0, reply.content(), lines));
    }

    private static List<String> how(AgentTools tools, Ended ended) {
        List<String> lines = new ArrayList<>(tools.log());
        String end = ended.limit().isEmpty() ? "It stopped by itself: \"" + OneLine.of(ended.lastWords())
                + "\""
                : "Stopped by a limit of ours: " + ended.limit() + ". Asked all the same, it says:";
        lines.addAll(Screen.fold(end, ""));
        return lines;
    }
}
