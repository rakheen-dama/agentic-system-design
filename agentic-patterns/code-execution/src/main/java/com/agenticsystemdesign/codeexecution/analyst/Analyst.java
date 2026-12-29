package com.agenticsystemdesign.codeexecution.analyst;

import com.agenticsystemdesign.codeexecution.analyst.Answer.Kind;
import com.agenticsystemdesign.codeexecution.gateway.Message;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Sends the question to the data: the model writes a program, or a query, and code runs it. */
public final class Analyst {

    private static final int MOST_TRIES = 3;
    private static final int LONGEST_REPLY = 900;

    private final ModelGateway gateway;

    public Analyst(ModelGateway gateway) {
        this.gateway = gateway;
    }

    /** At most three tries. In between, the model learns why the last one stopped, and nothing that it printed or read. */
    public Answer answer(Run run, String question, Language language) {
        var talk = new ArrayList<>(List.of(Message.system(language.prompt()), Message.user("Ines: " + question)));
        var tries = new ArrayList<Attempt>();
        while (tries.size() < MOST_TRIES && !sameTwice(tries)) {
            Reply reply = write(run, language, talk);
            if (reply.cantTell() != null) {
                return Answer.of(Kind.CANT_TELL, reply.cantTell(), language, tries);
            }
            Attempt attempt = reply.code().map(language::run).orElse(Attempt.NOTHING_WRITTEN);
            tries.add(attempt);
            record(run, language, attempt);
            if (attempt.ending() == Ending.NO_SANDBOX) {
                return Answer.of(Kind.NO_SANDBOX, null, language, tries);
            }
            if (attempt.finished()) {
                return Answer.of(Kind.PRINTED, attempt.printed(), language, tries);
            }
            talk.add(Message.assistant(reply.text()));
            talk.add(Message.user(again(language, attempt)));
        }
        return Answer.of(Kind.NONE, null, language, tries);
    }

    private Reply write(Run run, Language language, List<Message> talk) {
        ModelResponse reply = gateway.complete(run, new ModelRequest(language.noun(), talk, List.of(), LONGEST_REPLY,
                false, null, 0.0));
        return new Reply(reply.content(), reply.finishReason() == ModelResponse.FinishReason.STOP);
    }

    /** The same text has run and stopped twice: a third time won't help. */
    private static boolean sameTwice(List<Attempt> tries) {
        return tries.size() > 1 && tries.getLast().ending() != Ending.NOTHING_WRITTEN
                && tries.getLast().code().equals(tries.get(tries.size() - 2).code());
    }

    /** Our words, a number, and a line that the model wrote itself: there is no place in it for a row. */
    private static String again(Language language, Attempt attempt) {
        String why = attempt.ending() == Ending.NOTHING_WRITTEN ? "the reply had no complete " + language.noun()
                : attempt.stop();
        String where = attempt.line() == 0 ? ""
                : " (line %d of the %s: %s)".formatted(attempt.line(), language.noun(), attempt.lineOfCode());
        return """
                The %1$s stopped: %3$s%4$s
                Ines saw nothing of it. Write the whole %1$s again, corrected, in one ```%2$s block."""
                .formatted(language.noun(), language.block(), why, where);
    }

    private static void record(Run run, Language language, Attempt attempt) {
        run.record(language.noun().toUpperCase(Locale.ROOT), Map.of("ending", attempt.ending(), "calls", attempt.reads().calls(),
                "refused", attempt.reads().refusals().size(), "code", attempt.code()));
    }
}
