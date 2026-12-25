package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Person;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Asks the desk and its rivals the same questions. Only the desk shows something first, so only there one picks. */
@Component
public class Exam {

    public enum Candidate {
        RAW_SQL("SQL over the tills' tables"), CLEAN_SQL("SQL over the clean tables"), DESK("The desk");

        final String title;

        Candidate(String title) {
            this.title = title;
        }
    }

    private final UncheckedSql uncheckedSql;
    private final Desk desk;
    private final Person edda;
    private final Runs runs;

    public Exam(UncheckedSql uncheckedSql, Desk desk, People people, Runs runs) {
        this.uncheckedSql = uncheckedSql;
        this.desk = desk;
        this.edda = people.find("Edda").orElseThrow(); // she sees all cinemas, as the rivals do
        this.runs = runs;
    }

    /**
     * Ends at the first answer that nobody heard: the rest would only cost time, and unseen questions stay unseen.
     *
     * @param each gets every result at once
     */
    public ExamReport sit(List<Candidate> candidates, List<ExamQuestion> questions, Consumer<Result> each) {
        List<Result> results = new ArrayList<>();
        for (ExamQuestion question : questions) {
            for (Candidate candidate : candidates) {
                Answer answer = ask(candidate, question);
                Result result = new Result(candidate, question, answer, Grader.grade(question, answer),
                        Grader.unread(question, answer));
                results.add(result);
                each.accept(result);
                if (result.grade() == Grade.NOT_HEARD || result.unread() == Grade.NOT_HEARD) {
                    return new ExamReport(candidates, questions.size(), results);
                }
            }
        }
        return new ExamReport(candidates, questions.size(), results);
    }

    private Answer ask(Candidate candidate, ExamQuestion question) {
        try {
            return switch (candidate) {
                case RAW_SQL -> Answer.of(uncheckedSql.overRawTables(question.question(), runs.start()));
                case CLEAN_SQL -> Answer.of(uncheckedSql.overCleanTables(question.question(), runs.start()));
                case DESK -> askDesk(question);
            };
        } catch (ModelException | LimitException | GateException | DataAccessException e) {
            return Answer.notHeard(e.getMessage());
        }
    }

    /** A careful person picks the offer that means what they asked, wherever it stands, or else none of them. */
    private Answer askDesk(ExamQuestion question) {
        Reply reply = desk.ask(edda, question.question());
        List<Offer> offers = reply.offers();
        Optional<Offer> right = offers.stream().filter(offer -> offer.meaning().isEmpty()
                ? question.kind() == Kind.ONE_OFF : question.key() != null && question.key().is(offer.meaning().get()))
                .findFirst();
        if (right.isPresent()) {
            return Answer.of(desk.choose(reply.question(), right.get().id()), offers);
        }
        Answer answer = Answer.of(reply, offers);
        return offers.isEmpty() || offers.getFirst().meaning().isPresent() ? answer // the grader sees that it is wrong
                : answer.unread(Answer.of(desk.choose(reply.question(), offers.getFirst().id()), List.of()));
    }
}
