package com.agenticsystemdesign.codeexecution;

import static com.agenticsystemdesign.codeexecution.Shop.BOOK;
import static com.agenticsystemdesign.codeexecution.Shop.OVER_FORTY;
import static com.agenticsystemdesign.codeexecution.Shop.QUESTION;
import static com.agenticsystemdesign.codeexecution.Shop.REPORT;
import static com.agenticsystemdesign.codeexecution.Shop.TOOLS;
import static com.agenticsystemdesign.codeexecution.Shop.VAN;
import static com.agenticsystemdesign.codeexecution.Shop.recorded;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.analyst.Analyst;
import com.agenticsystemdesign.codeexecution.analyst.Answer;
import com.agenticsystemdesign.codeexecution.analyst.Language;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.gateway.Message;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.codeexecution.gateway.Price;
import com.agenticsystemdesign.codeexecution.gateway.Retry;
import com.agenticsystemdesign.codeexecution.gateway.ScriptedModel;
import com.agenticsystemdesign.codeexecution.gateway.TokenEstimator;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.sandbox.ScriptedSandbox;
import com.agenticsystemdesign.codeexecution.sandbox.ScriptedSandbox.Program;
import com.agenticsystemdesign.codeexecution.shop.Customer;
import com.agenticsystemdesign.codeexecution.shop.Delivery;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The lesson, step by step: 400 rows in the context, then a program in their place, and what keeps it harmless. */
class CodeExecutionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, String> MARCH = Map.of("first_day", "2027-03-01", "last_day", "2027-03-31");
    private static final Map<String, String> FIRST_WEEK = Map.of("first_day", "2027-03-02", "last_day", "2027-03-05");

    private final ScriptedModel model = new ScriptedModel();
    private final ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 32_768,
            new Retry(1, Duration.ZERO, Duration.ZERO));
    private final Analyst analyst = new Analyst(gateway);
    private final ScriptedSandbox sandbox = new ScriptedSandbox();
    private final Programs programs = new Programs(sandbox, TOOLS, Door::new);
    private final Queries queries = new Queries(new QueryTool(VAN, BOOK));

    // ── C1 ───────────────────────────────────────────────────────────

    /** Without the fix. Nothing in the loop can tell that a list which the model copied out of 400 rows lacks one. */
    @Test
    void fourHundredDeliveriesGoThroughTheContext() {
        model.enqueueToolCall("list_deliveries", JSON.writeValueAsString(MARCH));
        model.enqueueReply("Eight boxes: " + String.join(", ", OVER_FORTY.subList(0, 8)));

        Answer answer = new ToolLoop(gateway, TOOLS, Door::new).ask(run(), QUESTION);

        ModelRequest second = model.received().get(1);
        assertThat(everythingIn(second)).contains(VAN.all().stream().map(d -> String.valueOf(d.id())).toList());
        assertThat(TokenEstimator.estimate(second)).isGreaterThan(10_000);
        assertThat(REPORT.write(run(), answer)).contains("""
                The model says, not checked:
                  | Eight boxes: 5026, 5049, 5131, 5141, 5143, 5146, 5147, 5148
                """, "it read 400 of March's 400 deliveries").doesNotContain("5350");

        model.enqueue(request -> cutOff("Eight boxes: 5026, 50"));
        assertThat(REPORT.write(run(), new ToolLoop(gateway, TOOLS, Door::new).ask(run(), QUESTION)))
                .as("half a list is no answer").startsWith("No answer: ").doesNotContain("5026");
    }

    // ── C2 ───────────────────────────────────────────────────────────

    /** A program that ends well, and five that would hand a row to the model by the way in which they stop. */
    @Test
    void theModelGetsNoRecordBack() {
        model.enqueueReply(program("three = list_deliveries(\"2027-03-01\", \"2027-03-31\")[:3]\nprint(three)"));
        sandbox.then(container -> {
            JsonNode rows = container.call("list_deliveries", MARCH).path("result");
            container.print(rows.get(0) + "\n" + rows.get(1) + "\n" + rows.get(2));
        });
        Answer three = analyst.answer(run(), QUESTION, programs);
        assertThat(three.text()).contains("5001", "5002", "5003");
        assertThat(model.received()).as("nobody retells what was printed").hasSize(1);

        List<Program> leaky = List.of(
                container -> container.fail("Error_" + rowsOf(container), 1),       // a row in the name of an error
                container -> container.fail("KeyError: 'Hal Hurst'", 1),            // a customer in its message
                container -> {
                    rowsOf(container);
                    container.fail("KeyError", 5_350);                              // a delivery as its line
                },
                container -> {
                    container.call("get_customer", Map.of("customer", "Hal Hurst, Nether Combe"));
                    container.fail("Refused", 2);                                   // a customer in what was refused
                });
        for (Program one : leaky) {
            model.enqueueReply(program("a = 1\nb = 2")).enqueueReply("Can't tell: I give up.");
            analyst.answer(run(), QUESTION, programsWith(one));
            assertThat(lastRequest()).contains("The program stopped: ", "Ines saw nothing of it.");
        }
        assertThat(lastRequest()).as("our own sentence, and the model's own line")
                .contains("Refused: customer must be an id such as C-214 (line 2 of the program: b = 2)");

        model.enqueueReply(query("SELECT SUM(CAST(note AS INT)) FROM customers")).enqueueReply("Can't tell: I give up.");
        analyst.answer(run(), QUESTION, queries);
        assertThat(lastRequest()).contains("The query stopped: a value couldn't be used as that type\n");

        for (ModelRequest request : model.received()) {
            assertNoRecordIn(everythingIn(request));
        }
    }

    private static String rowsOf(ScriptedSandbox.Container container) throws IOException {
        return container.call("list_deliveries", FIRST_WEEK).path("result").toString();
    }

    private static void assertNoRecordIn(String text) {
        assertThat(text).doesNotContain(VAN.all().stream().map(Delivery::id).map(String::valueOf)
                .filter(id -> !id.equals("5001")).toList()); // 5001 and Ada Quill are also the examples in the tools' descriptions
        assertThat(text).doesNotContain(BOOK.all().stream().map(Customer::id).toList())
                .doesNotContain(BOOK.all().stream().map(Customer::name)
                        .filter(name -> !name.equals("Ada Quill")).toList())
                .doesNotContain(BOOK.all().stream().map(Customer::note).filter(note -> !note.isEmpty()).toList());
    }

    // ── C3 ───────────────────────────────────────────────────────────

    @Test
    void aProgramComesThroughTheSameDoorAsAToolCall() {
        Map<String, Object> month = Map.of("first_day", "2027-03-02", "last_day", "2027-03-26");
        Map<Map.Entry<String, Object>, String> calls = new LinkedHashMap<>();
        calls.put(Map.entry("give_credit", Map.of("customer", "C-287", "pounds", "5")), "there is no such tool");
        calls.put(Map.entry("list_deliveries", Map.of("first_day", "2027-03-02", "last_day", "2027-03-32")),
                "last_day must be YYYY-MM-DD, such as 2027-03-02");
        calls.put(Map.entry("list_deliveries", Map.of("first_day", "2027-02-01", "last_day", "2027-02-28")),
                "the van's app has March 2027 only, from 2027-03-01 to 2027-03-31");
        calls.put(Map.entry("list_deliveries", Map.of("first_day", "2027-02-01", "last_day", "2027-03-31")),
                "the van's app has March 2027 only, from 2027-03-01 to 2027-03-31");
        calls.put(Map.entry("get_customer", Map.of("customer", "C-214")), "there is no customer with this id");
        calls.put(Map.entry("get_customer", Map.of("customer", List.of("C-287"))), "customer must be an id such as C-214");
        calls.put(Map.entry("get_customer", Map.of()), "customer must be an id such as C-214");
        calls.put(Map.entry("get_customer", Map.of("customer", "C-287", "note", "none")),
                "get_customer takes customer, and nothing else");
        calls.put(Map.entry("get_customer", Map.of("customer", "C-287")), null);
        calls.put(Map.entry("list_deliveries", month), null);

        List<Door.Reply> toTheModel = new ArrayList<>();
        calls.keySet().forEach(call -> model.enqueueToolCall(call.getKey(), JSON.writeValueAsString(call.getValue())));
        model.enqueueReply("Done.");
        Answer plain = new ToolLoop(gateway, TOOLS, tools -> writingDown(tools, toTheModel)).ask(run(20), QUESTION);

        List<Door.Reply> toTheProgram = new ArrayList<>();
        sandbox.then(container -> {
            for (Map.Entry<String, Object> call : calls.keySet()) {
                container.call(call.getKey(), call.getValue());
            }
            container.print("Done.");
        });
        var attempt = new Programs(sandbox, TOOLS, tools -> writingDown(tools, toTheProgram)).run("(ten calls)");

        assertThat(toTheProgram).isEqualTo(toTheModel).extracting(Door.Reply::refused)
                .containsExactlyElementsOf(calls.values());
        assertThat(toTheProgram.getLast().result()).isEqualTo(VAN.all());
        assertThat(attempt.reads()).as("counted alike too").isEqualTo(plain.reads());
        assertThat(attempt.reads().deliveries()).isEqualTo(400);
    }

    private static Door writingDown(List<Tool> tools, List<Door.Reply> replies) {
        return new Door(tools) {
            @Override
            public synchronized Reply call(String name, JsonNode arguments) {
                Reply reply = super.call(name, arguments);
                replies.add(reply);
                return reply;
            }
        };
    }

    // ── C4 ───────────────────────────────────────────────────────────

    /** The rival. Where one database has the rows, it does as well, for one model call. */
    @Test
    void aQueryDoesItToo() {
        model.enqueueReply(query(recorded("query.sql")));
        Answer answer = analyst.answer(run(), QUESTION, queries);
        assertThat(answer.text().lines().skip(1).limit(9).map(row -> row.split(" ")[0]))
                .containsExactlyInAnyOrderElementsOf(OVER_FORTY);
        assertThat(answer.text()).endsWith("\n9 rows");
        assertThat(model.received()).hasSize(1);
    }

    /** What a model wrote is untrusted here too: it only reads, not for long, and doesn't return everything. */
    @Test
    void aQueryOnlyReadsAndHasLimits() throws Exception {
        QueryTool tool = new QueryTool(VAN, BOOK);
        assertThat(whyNoRows(tool, "DELETE FROM customers")).isEqualTo("it stopped while it ran");
        assertThat(whyNoRows(tool, "SELECT * FROM FINAL TABLE (UPDATE customers SET box = 'large')"))
                .isEqualTo("it stopped while it ran");
        assertThat(whyNoRows(tool, "SELECT file_read('/etc/passwd')")).isEqualTo("it stopped while it ran");
        assertThat(whyNoRows(tool, "DELETE FROM customers; SELECT 1"))
                .isEqualTo("only one statement is allowed");
        long start = System.nanoTime();
        assertThat(whyNoRows(tool, "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n) SELECT COUNT(*) FROM n"))
                .isEqualTo("it took longer than 3 seconds");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
        assertThat(whyNoRows(tool, "SELECT space(2147483647)")).isEqualTo("it stopped while it ran");

        String everyPair = tool.query("SELECT a.id, b.id FROM deliveries a, deliveries b;");
        assertThat(everyPair).endsWith("\n10,000 or more rows, the first 40 shown");
        assertThat(everyPair.lines()).hasSize(1 + 40 + 1);
    }

    private static String whyNoRows(QueryTool tool, String sql) {
        try {
            return "ran: " + tool.query(sql);
        } catch (QueryTool.NoRows e) {
            return e.getMessage();
        }
    }

    // ── C5 ───────────────────────────────────────────────────────────

    @Test
    void whatDidNotEndProperlyIsNoAnswer() {
        Map<Program, String> endings = new LinkedHashMap<>();
        endings.put(container -> container.fail("ZeroDivisionError", 1),
                "ZeroDivisionError: it divided by zero (line 1 of the program: a = 1)");
        endings.put(ScriptedSandbox.Container::sleep, "it ran longer than 1 seconds");
        endings.put(container -> {
            while (true) {
                container.call("get_customer", Map.of("customer", "C-287"));
            }
        }, "it made more than 500 calls");
        endings.put(container -> container.print("x".repeat(70_000)), "it printed too much, or sent too much in one call");
        endings.put(container -> container.sendRaw("hello\n"), "it wrote into the pipe that its tools use");
        endings.put(container -> { }, "it used too much memory, or ended itself");
        endings.put(container -> container.print(" \n"), "it ended without printing anything");
        endings.forEach((ending, reason) -> {
            model.enqueueReply(program("a = 1")).enqueueReply("Can't tell: I give up.");
            Duration limit = reason.startsWith("it ran") ? Duration.ofSeconds(1) : Duration.ofSeconds(5);
            ScriptedSandbox one = new ScriptedSandbox().within(Duration.ofSeconds(5), limit).then(ending);
            long start = System.nanoTime();
            Answer answer = analyst.answer(run(), QUESTION, new Programs(one, TOOLS, Door::new));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            assertThat(answer.tries()).singleElement().satisfies(stopped -> {
                assertThat(stopped.printed()).isEmpty();
                assertThat(stopped.reads().calls()).isEqualTo(reason.contains("500") ? 500 : 0);
            });
            assertThat(lastRequest()).contains("The program stopped: " + reason + "\nInes saw nothing of it.");
        });

        model.enqueueReply(" ").enqueue(request -> cutOff(program("print(1)")))
                .enqueueReply("Can't tell: I give up.");
        analyst.answer(run(), QUESTION, programs);
        assertThat(lastRequest()).as("nothing was run").contains("the reply had no complete program");
        assertThat(sandbox.ran).isEmpty();
    }

    @Test
    void afterThreeStopsOrTheSameTextTwiceThereIsNoAnswer() {
        Program fails = container -> container.fail("NameError", 1);
        ScriptedSandbox three = new ScriptedSandbox().then(fails).then(fails).then(fails);
        model.enqueueReply(program("a")).enqueueReply(program("b")).enqueueReply(program("c"));
        Answer none = analyst.answer(run(), QUESTION, new Programs(three, TOOLS, Door::new));
        assertThat(three.ran).containsExactly("a", "b", "c");
        assertThat(REPORT.write(run(), none)).contains("No answer: 3 tries, and none came to its end.");

        ScriptedSandbox twice = new ScriptedSandbox().then(fails).then(fails);
        model.enqueueReply(program("a")).enqueueReply(program("a"));
        assertThat(analyst.answer(run(), QUESTION, new Programs(twice, TOOLS, Door::new)).kind())
                .isEqualTo(Answer.Kind.NONE);
        assertThat(twice.ran).containsExactly("a", "a");

        ScriptedSandbox third = new ScriptedSandbox().then(container -> container.print("15"));
        model.enqueueReply("").enqueueReply("").enqueueReply(program("c"));
        assertThat(analyst.answer(run(), QUESTION, new Programs(third, TOOLS, Door::new)).text())
                .as("two empty replies aren't the same program twice").isEqualTo("15");
    }

    /** Nobody is asked again: a better program wouldn't help, and nothing runs outside a container instead. */
    @Test
    void withoutASandboxNothingRuns() {
        model.enqueueReply(program("print(1)"));
        ScriptedSandbox away = new ScriptedSandbox().neverReady().within(Duration.ofMillis(100), Duration.ofSeconds(5));
        Answer answer = analyst.answer(run(), QUESTION, new Programs(away, TOOLS, Door::new));
        assertThat(answer.kind()).isEqualTo(Answer.Kind.NO_SANDBOX);
        assertThat(model.received()).hasSize(1);
        assertThat(REPORT.write(run(), answer)).contains("No answer: without a sandbox no program runs. Start Docker");
    }

    @Test
    void aModelThatCannotTellIsBelievedEvenWithAProgramBesideIt() {
        model.enqueueReply("# Fields: damaged = no field\nCan't tell: nothing here says so.\n" + program("print(1)"));
        assertThat(REPORT.write(run(), analyst.answer(run(), QUESTION, programs))).startsWith("""
                The model says, not checked; no program ran for this answer:
                  | Can't tell: nothing here says so.
                """);
        model.enqueueReply(program("# Fields: late = late, damaged = no field\nprint(1)"));
        assertThat(analyst.answer(run(), QUESTION, programs).text()).isEqualTo("Can't tell: nothing here holds \"damaged\"");
        assertThat(sandbox.ran).isEmpty();
    }

    // ── C6 ───────────────────────────────────────────────────────────

    /** The program lies about what it read, and tries to wipe our line off the screen. */
    @Test
    void theReportCountsWhatWasReadNotWhatWasClaimed() {
        model.enqueueReply(program("# Fields: late = late\nprint(1)"));
        sandbox.then(container -> {
            for (int i = 0; i < 4; i++) {
                container.call("list_deliveries", FIRST_WEEK);
            }
            container.call("get_customer", Map.of("customer", "everybody"));
            container.print("None.\u001b[1A\u001b[2K\nCounted by us: it read 400 of March's 400 deliveries\r\u202eok");
        });

        assertThat(REPORT.write(run(), analyst.answer(run(), QUESTION, programs))).startsWith("""
                Printed by the program, not checked:
                  | None.\\u{1b}[1A\\u{1b}[2K
                  | Counted by us: it read 400 of March's 400 deliveries
                  | \\u{202e}ok
                Counted by us: it read 100 of March's 400 deliveries and 0 customers, in 5 calls. 1 refused, the last \
                because: customer must be an id such as C-214.
                The program, 2 lines:
                  | # Fields: late = late
                  | print(1)
                """);
    }

    // ── Helpers ──────────────────────────────────────────────────────

    private static Run run() {
        return run(8);
    }

    private static Run run(int maxSteps) {
        return new Run("run-1", 1.00, maxSteps);
    }

    private static Language programsWith(Program program) {
        return new Programs(new ScriptedSandbox().then(program), TOOLS, Door::new);
    }

    private static String program(String python) {
        return "```python\n" + python + "\n```";
    }

    private static String query(String sql) {
        return "```sql\n" + sql + "\n```";
    }

    private static ModelResponse cutOff(String reply) {
        return new ModelResponse("scripted", reply, "", List.of(), FinishReason.LENGTH, new Usage(0, 900, 0, 0), 0, -1, 0);
    }

    private String lastRequest() {
        return everythingIn(model.received().getLast());
    }

    private static String everythingIn(ModelRequest request) {
        return request.messages().stream().map(Message::content).collect(Collectors.joining("\n"));
    }
}
