package com.agenticsystemdesign.dataanalystagent.web;

import com.agenticsystemdesign.dataanalystagent.answer.AnswerText;
import com.agenticsystemdesign.dataanalystagent.answer.AnswerText.Line;
import com.agenticsystemdesign.dataanalystagent.answer.Wording;
import com.agenticsystemdesign.dataanalystagent.compile.Compiler;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Person;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gate.Comparison;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.naive.FormReader;
import com.agenticsystemdesign.dataanalystagent.naive.FormReader.Form;
import com.agenticsystemdesign.dataanalystagent.naive.ProseWriter;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** What the desk is compared with. Nothing here is saved, and nothing here is an answer of the desk's. */
@RestController
@RequestMapping(path = "/comparisons", consumes = MediaType.APPLICATION_JSON_VALUE)
class ComparisonController {

    enum Tables { RAW, CLEAN }

    enum Logins { OWN, SHARED }

    record SqlRequest(String question, Tables tables) { }

    record StatementRequest(String sql, Logins login) { }

    record QuestionRequest(String question) { }

    /** @param problem why there is no table */
    record SqlView(String runId, String sql, Table table, String problem) { }

    record FormView(String runId, Form form, String heading, Object figure) { }

    /** @param lines what the model read */
    record ProseView(String runId, String sentence, List<Line> lines, String text) { }

    private final UncheckedSql uncheckedSql;
    private final FormReader formReader;
    private final ProseWriter proseWriter;
    private final Desk desk;
    private final AnswerText answerText;
    private final Wording wording;
    private final Compiler compiler;
    private final Gate gate;
    private final Person edda;
    private final People people;
    private final Runs runs;

    ComparisonController(UncheckedSql uncheckedSql, FormReader formReader, ProseWriter proseWriter, Desk desk,
                         AnswerText answerText, Wording wording, Compiler compiler, Gate gate, People people,
                         Runs runs) {
        this.uncheckedSql = uncheckedSql;
        this.formReader = formReader;
        this.proseWriter = proseWriter;
        this.desk = desk;
        this.answerText = answerText;
        this.wording = wording;
        this.compiler = compiler;
        this.gate = gate;
        this.people = people;
        this.edda = people.find("Edda").orElseThrow();
        this.runs = runs;
    }

    @PostMapping("/sql")
    SqlView sql(@RequestBody SqlRequest request) {
        String question = QuestionController.text("question", request.question());
        Run run = runs.start();
        UncheckedSql.Reply reply = request.tables() == Tables.CLEAN ? uncheckedSql.overCleanTables(question, run)
                : uncheckedSql.overRawTables(question, run);
        return switch (reply) {
            case UncheckedSql.Reply.Rows(String sql, Table table) -> new SqlView(run.id(), sql, table, null);
            case UncheckedSql.Reply.No() -> new SqlView(run.id(), null, null, "the model said no");
            case UncheckedSql.Reply.Asks() -> new SqlView(run.id(), null, null, "the model asked back");
            case UncheckedSql.Reply.Failed(String problem) -> new SqlView(run.id(), null, null, problem);
        };
    }

    /** A statement that a person wrote, as Piers: it stands where the model's SQL would. */
    @PostMapping("/statement")
    SqlView statement(@RequestBody StatementRequest request) {
        if (request.sql() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "sql is missing");
        }
        Comparison login = request.login() == Logins.SHARED ? Comparison.SHARED_LOGIN : Comparison.OWN_LOGIN;
        try {
            return new SqlView(null, request.sql(), gate.compare(login, request.sql()), null);
        } catch (GateException e) {
            return new SqlView(null, request.sql(), null, e.kind() + ": " + e.getMessage());
        }
    }

    @PostMapping("/form")
    FormView form(@RequestBody QuestionRequest request) {
        Run run = runs.start();
        Sight sight = people.sight(edda);
        Form form = formReader.fill(QuestionController.text("question", request.question()), run);
        return formReader.meaning(form, sight).map(meaning -> new FormView(run.id(), form,
                wording.heading(meaning, sight), gate.compare(Comparison.CLEAN_TABLES, compiler.sql(meaning)).rows()
                        .getLast().getLast())).orElse(new FormView(run.id(), form, null, null));
    }

    @PostMapping("/prose")
    ProseView prose(@RequestBody QuestionRequest request) {
        String question = QuestionController.text("question", request.question());
        Reply reply = desk.ask(edda, question);
        if (reply.result().isEmpty() || !(reply.result().get().query() instanceof OfficialQuery official)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "no agreed figure: " + reply.text());
        }
        Meaning meaning = official.reading().meaning();
        List<Line> lines = answerText.lines(meaning, reply.result().get().table());
        Run run = runs.start();
        return new ProseView(run.id(), proseWriter.write(question, meaning, lines, run), lines, reply.text());
    }
}
