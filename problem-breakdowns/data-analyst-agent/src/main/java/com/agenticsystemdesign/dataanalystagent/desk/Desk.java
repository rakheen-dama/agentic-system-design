package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.answer.AnswerText;
import com.agenticsystemdesign.dataanalystagent.answer.Questions;
import com.agenticsystemdesign.dataanalystagent.answer.Results;
import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.answer.Wording;
import com.agenticsystemdesign.dataanalystagent.compile.Compiler;
import com.agenticsystemdesign.dataanalystagent.desk.Reply.Status;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gate.Ran;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffSql;
import com.agenticsystemdesign.dataanalystagent.read.AlreadyChosen;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.read.Outcome;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Component;

/**
 * Takes a question to its answer through one of two doors: an agreed figure, or a query that a model writes. Which one
 * it was decides the label, and the person's own login decides what either can see.
 */
@Component
public class Desk {

    private static final Logger LOG = LoggerFactory.getLogger(Desk.class);

    /** One question on its way. */
    private record Case(UUID id, Person person, Sight sight, String text, Run run) { }

    private final People people;
    private final QuestionReader reader;
    private final Compiler compiler;
    private final OneOffSql oneOffSql;
    private final Gate gate;
    private final Results results;
    private final Questions questions;
    private final AnswerText answerText;
    private final Wording wording;
    private final Runs runs;

    public Desk(People people, QuestionReader reader, Compiler compiler, OneOffSql oneOffSql, Gate gate,
                Results results, Questions questions, AnswerText answerText, Wording wording, Runs runs) {
        this.people = people;
        this.reader = reader;
        this.compiler = compiler;
        this.oneOffSql = oneOffSql;
        this.gate = gate;
        this.results = results;
        this.questions = questions;
        this.answerText = answerText;
        this.wording = wording;
        this.runs = runs;
    }

    public Reply ask(Person person, String question) {
        UUID id = questions.open(person, question);
        Case asked = new Case(id, person, people.sight(person), question, runs.start());
        return reply(asked, () -> reader.read(id, question, asked.sight(), asked.run()));
    }

    /**
     * Whoever asked is in the question's own row. A request can't say it.
     *
     * @throws AlreadyChosen if the question has its choice, or never had this offer
     */
    public Reply choose(UUID id, UUID offer) {
        Questions.Asked before = questions.find(id).orElseThrow();
        Person person = people.find(before.person()).orElseThrow();
        Case asked = new Case(id, person, people.sight(person), before.text(), runs.start());
        Outcome chosen = reader.agree(id, offer, asked.sight());
        boolean answered = false;
        try {
            Reply reply = reply(asked, () -> chosen);
            answered = reply.status() != Status.BROKEN_OFF;
            return reply;
        } finally {
            if (!answered) {
                reader.giveBack(id); // so that the person can pick again
            }
        }
    }

    private Reply reply(Case asked, Supplier<Outcome> read) {
        Reply reply;
        try {
            reply = switch (read.get()) {
                case Outcome.Agreed(var reading) ->
                        answer(asked, gate.run(asked.person().login(), compiler.compile(reading)));
                case Outcome.Offered(String why, List<Offer> offers) -> offer(asked, why, offers);
                case Outcome.OneOff() -> oneOff(asked);
                case Outcome.Decline(String why) -> say(asked, Status.DECLINED, why);
            };
        } catch (LimitException e) {
            reply = say(asked, Status.BROKEN_OFF, "Stopped: " + e.getMessage() + ".");
        } catch (ModelException | GateException | DataAccessResourceFailureException outage) {
            throw outage; // the web layer says which one it is
        } catch (RuntimeException | StackOverflowError e) {
            LOG.error("question {} broke off", asked.id(), e);
            reply = say(asked, Status.BROKEN_OFF, "Something went wrong here, and not with your question. It is kept.");
        }
        questions.settle(asked.id(), reply.status().name());
        return reply;
    }

    private Reply answer(Case asked, Ran ran) {
        SavedResult result = results.save(asked.id(), ran);
        return new Reply(asked.id(), asked.run().id(), Status.ANSWERED, answerText.of(result, asked.sight()), List.of(),
                Optional.of(result));
    }

    private Reply oneOff(Case asked) {
        return switch (oneOffSql.answer(asked.text(), asked.person().login(), asked.run())) {
            case OneOffAnswer.Answered(Ran ran) -> answer(asked, ran);
            case OneOffAnswer.No() -> say(asked, Status.DECLINED, "The tables don't seem to answer that.");
            case OneOffAnswer.Asks() ->
                    say(asked, Status.OFFERED, "This can be read in two ways. Please say it another way.");
            case OneOffAnswer.GaveUp(int attempts, String problem) -> say(asked, Status.STOPPED,
                    "No answer: %d queries, and none that holds. The last problem: %s".formatted(attempts, problem));
            case OneOffAnswer.TooSlow() -> say(asked, Status.STOPPED, "No answer: the query took more than 5 seconds.");
        };
    }

    private Reply offer(Case asked, String why, List<Offer> offers) {
        StringBuilder text = new StringBuilder(Wording.lines("You asked: ", asked.text())).append(why).append("\n");
        offers.forEach(offer -> text.append(wording.offer(offers.indexOf(offer) + 1, offer, asked.sight())));
        return new Reply(asked.id(), asked.run().id(), Status.OFFERED, text.toString(), offers, Optional.empty());
    }

    private static Reply say(Case asked, Status status, String text) {
        return new Reply(asked.id(), asked.run().id(), status, text, List.of(), Optional.empty());
    }
}
