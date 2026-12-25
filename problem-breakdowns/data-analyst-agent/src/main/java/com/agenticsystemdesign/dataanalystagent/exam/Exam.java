package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Person;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.desk.Reply.Status;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Asks the desk and its rivals the same questions. The desk's own questions are followed only to a one-off query. */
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
                Result result = new Result(candidate, question, answer, Grader.grade(question, answer));
                results.add(result);
                each.accept(result);
                if (result.grade() == Grade.NOT_HEARD) {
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
                case DESK -> Answer.of(askDesk(question));
            };
        } catch (ModelException | LimitException | GateException | DataAccessException e) {
            return Answer.notHeard(e.getMessage());
        }
    }

    private Reply askDesk(ExamQuestion question) {
        Reply reply = desk.ask(edda, question.question());
        Option query = new Option.WriteQuery();
        return question.kind() == Kind.ONE_OFF && reply.status() == Status.ASKED && reply.options().contains(query)
                ? desk.choose(reply.question(), query) : reply;
    }
}
