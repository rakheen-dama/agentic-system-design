package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.answer.AnswerText;
import com.agenticsystemdesign.dataanalystagent.answer.Questions;
import com.agenticsystemdesign.dataanalystagent.answer.Results;
import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.answer.Wording;
import com.agenticsystemdesign.dataanalystagent.compile.Compiler;
import com.agenticsystemdesign.dataanalystagent.desk.Reply.Status;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.Ran;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffSql;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import com.agenticsystemdesign.dataanalystagent.read.Outcome;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Takes a question to its answer through one of two doors: an agreed figure, or a query that a model writes. Which one
 * it was decides the label, and the person's own login decides what either can see.
 */
@Component
public class Desk {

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
    private final Runs runs;

    public Desk(People people, QuestionReader reader, Compiler compiler, OneOffSql oneOffSql, Gate gate,
                Results results, Questions questions, AnswerText answerText, Runs runs) {
        this.people = people;
        this.reader = reader;
        this.compiler = compiler;
        this.oneOffSql = oneOffSql;
        this.gate = gate;
        this.results = results;
        this.questions = questions;
        this.answerText = answerText;
        this.runs = runs;
    }

    public Reply ask(Person person, String question) {
        UUID id = questions.open(person, question);
        Case asked = new Case(id, person, people.sight(person), question, runs.start());
        return reply(asked, () -> reader.read(question, asked.sight(), asked.run()));
    }

    /** @param option one of those that the desk offered for this question */
    public Reply choose(UUID id, Option option) {
        Case asked = again(id, questions.find(id).orElseThrow().text());
        return reply(asked, () -> switch (option) {
            case Option.Agreed figure -> reader.choose(asked.text(), figure, asked.sight());
            case Option.WriteQuery() -> new Outcome.OneOff();
        });
    }

    /** For a question whose only gap was its dates. */
    public Reply choose(UUID id, String dates) {
        Questions.Asked before = questions.find(id).orElseThrow();
        Case asked = again(id, QuestionReader.withDates(before.text(), dates));
        Option.Agreed figure = (Option.Agreed) before.options().getFirst();
        return reply(asked, () -> reader.choose(before.text(), figure, dates, asked.sight()));
    }

    private Case again(UUID id, String text) {
        Person person = people.find(questions.find(id).orElseThrow().person()).orElseThrow();
        return new Case(id, person, people.sight(person), text, runs.start());
    }

    private Reply reply(Case asked, Supplier<Outcome> reading) {
        Reply reply;
        try {
            reply = switch (reading.get()) {
                case Outcome.Read(var read) -> answer(asked, gate.run(asked.person().login(), compiler.compile(read)));
                case Outcome.Ask ask -> askBack(asked, ask);
                case Outcome.OneOff() -> oneOff(asked);
                case Outcome.Decline(String why) -> say(asked, Status.DECLINED, why);
            };
        } catch (LimitException e) {
            reply = say(asked, Status.OUT_OF_BUDGET, "Stopped: " + e.getMessage() + ".");
        }
        questions.settle(asked.id(), reply.status().name(), asked.text(), reply.needsDates(), reply.options());
        return reply;
    }

    private Reply answer(Case asked, Ran ran) {
        SavedResult result = results.save(asked.id(), ran);
        return new Reply(asked.id(), asked.run().id(), Status.ANSWERED, answerText.of(result, asked.sight()), false,
                List.of(), Optional.of(result));
    }

    private Reply oneOff(Case asked) {
        String question = asked.text().replace(" ; ", " ");
        return switch (oneOffSql.answer(question, asked.person().login(), asked.run())) {
            case OneOffAnswer.Answered(Ran ran) -> answer(asked, ran);
            case OneOffAnswer.No() -> say(asked, Status.DECLINED, "The tables don't seem to answer that.");
            case OneOffAnswer.Asks() ->
                    say(asked, Status.ASKED, "This can be read in two ways. Please say it another way.");
            case OneOffAnswer.GaveUp(int attempts, String problem) -> say(asked, Status.STOPPED,
                    "No answer: %d queries, and none that holds. The last problem: %s".formatted(attempts, problem));
            case OneOffAnswer.TooSlow() -> say(asked, Status.STOPPED, "No answer: the query took more than 5 seconds.");
        };
    }

    /** Each option says what it leaves out, so that nobody has to click to find out. */
    private static Reply askBack(Case asked, Outcome.Ask ask) {
        String options = ask.options().stream().map(option -> "\n  %d. %s".formatted(ask.options().indexOf(option) + 1,
                told(option))).collect(Collectors.joining());
        return new Reply(asked.id(), asked.run().id(), Status.ASKED, ask.why() + options, ask.needsDates(),
                ask.options(), Optional.empty());
    }

    private static String told(Option option) {
        return switch (option) {
            case Option.Agreed(String figure, List<String> ignoring) -> Wording.figure(figure, ignoring);
            case Option.WriteQuery() -> "A query written for this question. It won't be an agreed figure";
        };
    }

    private static Reply say(Case asked, Status status, String text) {
        return new Reply(asked.id(), asked.run().id(), status, text, false, List.of(), Optional.empty());
    }
}
