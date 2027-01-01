package com.agenticsystemdesign.deepresearchagent.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.WithDatabase;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.report.Report;
import com.agenticsystemdesign.deepresearchagent.research.Outcome;
import com.agenticsystemdesign.deepresearchagent.research.Research;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.research.Row;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.sources.Found;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** What is written down comes back as it was, and nothing that goes wrong shows SQL or a password. */
class LedgerTest extends WithDatabase {

    private static final LocalDate DAY = LocalDate.of(2026, 5, 12);

    @Autowired private Ledger ledger;
    @Autowired private JdbcClient db;

    @Test
    void aReportIsReadBackAsItWasWritten() {
        for (Recorded run : Recorded.ALL) {
            Asked asked = new Asked("Should we?", "street lights", run.day(), Recorded.SINCE);
            int report = ledger.open(asked, List.of(run.question()));
            Result result = new Research(run.web().on(run.day()), new Library(ledger), new Reader(
                    ReplayedModel.gateway(ReplayedModel.of(run)), new Run("replay", 1.00, 400), asked.sold()),
                    Recorded.SINCE).ask(run.question());
            assertThat(ledger.report(report).orElseThrow().results()).as("nothing before it is finished").isEmpty();

            ledger.close(report, 1, result);

            assertThat(ledger.report(report)).as(run.toString()).hasValue(
                    new Ledger.Written(report, asked, List.of(run.question()), Map.of(1, result)));
            assertThat(withoutPageNumbers(Report.of(ledger.report(report).orElseThrow(), false))).as(run.toString())
                    .contains(withoutPageNumbers(run.saved().path("report").asString().split("\n\n")[1]));
        }
        assertThat(ledger.report(999_999)).isEmpty();
        assertThat(ledger.page(999_999)).isEmpty();
    }

    /** They go up with every page that is fetched, and can move the end of a line. */
    private static String withoutPageNumbers(String report) {
        return report.replaceAll(", page [0-9]+", "").replaceAll("\\s+", " ");
    }

    /** Of two newer pages from one day, the one that was asked first decides. The one asked first needn't be the first that was saved. */
    @Test
    void theNewerPagesComeBackInTheOrderInWhichTheyWereAsked() {
        SavedPage stands = saved("It stands.", DAY.plusDays(9));
        SavedPage finding = saved("We counted. Fewer.", DAY);
        SavedPage wrong = saved("It was wrong.", DAY.plusDays(9));
        for (List<AskedAgain> asked : List.of(
                List.of(new AskedAgain(wrong, Word.TAKEN_BACK, 2), new AskedAgain(stands, Word.STANDS, 2)),
                List.of(new AskedAgain(stands, Word.STANDS, 2), new AskedAgain(wrong, Word.TAKEN_BACK, 2)))) {
            boolean back = asked.getFirst().newer() == wrong;
            Row row = new Row(finding, 1, Outcome.ANSWERS, Optional.of(new Note("YES", 3, List.of(2), Found.THIS_PAGE, false, 0)), asked,
                    Optional.of(back ? Standing.TAKEN_BACK : Standing.COUNTS), back ? Optional.of(wrong) : Optional.empty());
            Result read = readBack(new Result(Result.Ended.SEARCHED, List.of("a", "b"), List.of(row)));
            assertThat(read.rows().getFirst().askedAgain()).isEqualTo(asked);
            assertThat(read.rows().getFirst().takenBack().isPresent()).as("what the report says of it").isEqualTo(back);
        }
    }

    /** Every outcome, every standing, every end, and every field of a note, filled and empty. */
    @Test
    void everyKindOfRowComesBackAsItWentIn() {
        List<Row> rows = new ArrayList<>();
        for (Outcome outcome : Outcome.values()) {
            if (outcome != Outcome.ANSWERS) {
                LocalDate published = outcome == Outcome.NO_DATE ? null : outcome == Outcome.TOO_OLD ? LocalDate.of(1, 1, 1) : DAY;
                rows.add(new Row(saved("A page.", published), 2, outcome, Optional.empty(), List.of(), Optional.empty(), Optional.empty()));
            }
        }
        for (Standing standing : Standing.values()) {
            Note note = switch (standing) {
                case COUNTS -> new Note("48", 2, List.of(2, 3), Found.THIS_PAGE, false, 3);
                case SELLS_IT -> new Note("100", 1, List.of(1), Found.THIS_PAGE, true, 0);
                case READ_IT_YOURSELF -> new Note("OPEN", 3, List.of(3), Found.THIS_PAGE, false, 1);
                case PASSES_IT_ON -> new Note("NO", 3, List.of(), Found.SOMEBODY_ELSE, true, 0);
                default -> new Note("0", 3, List.of(), Found.NOT_SAID, false, 0);
            };
            List<AskedAgain> asked = standing != Standing.COUNTS ? List.of() : Stream.of(Word.values()).map(word -> new AskedAgain(
                    saved("It stands.", DAY.plusDays(1)), word, word == Word.TAKEN_BACK || word == Word.STANDS ? 2 : 0)).toList();
            rows.add(new Row(saved("We counted. It fell.", DAY), 1, Outcome.ANSWERS, Optional.of(note), asked, Optional.of(standing),
                    standing == Standing.COUNTS ? Optional.empty() : Optional.of(rows.getFirst().page())));
        }
        for (Result.Ended ended : Result.Ended.values()) {
            Result result = new Result(ended, List.of("a \"b\" {c}, \\N", "", "d\ne"), rows);
            assertThat(readBack(result)).isEqualTo(result);
        }
        assertThat(readBack(new Result(Result.Ended.NO_MODEL, List.of(), List.of()))).isEqualTo(new Result(Result.Ended.NO_MODEL, List.of(),
                List.of()));
    }

    /** What a person asked comes back, too: days of long ago, quotes, and every word of a question. */
    @Test
    void whatWasAskedComesBackAsItWas() {
        for (LocalDate since : List.of(LocalDate.of(1, 1, 1), LocalDate.of(1582, 10, 10), LocalDate.of(2024, 2, 29))) {
            Asked asked = new Asked("Should \"we\", O'Neil {x} \\N \ud83d\ude00?", "lamps, 'new'", DAY, since);
            List<Question> list = List.of(new Question("How many percent more: 5 %?", Kind.PERCENT, List.of("null", "more", "ab")),
                    new Question("Do they last?", Kind.YES_NO, List.of("last")));
            int report = ledger.open(asked, list);
            assertThat(ledger.report(report)).hasValue(new Ledger.Written(report, asked, list, Map.of()));
        }
    }

    private SavedPage saved(String body, LocalDate published) {
        return new Library(ledger).save(new Page("https://a.example/1", "Title", "A", published, body));
    }

    private Result readBack(Result result) {
        int report = ledger.open(new Asked("A?", "x", DAY, DAY), List.of(new Question("Do they last?", Kind.YES_NO, List.of("last"))));
        ledger.close(report, 1, result);
        return ledger.report(report).orElseThrow().results().get(1);
    }

    @Test
    void theAppsLoginOwnsNothingAndReadsAndAddsOnly() {
        assertThat(db.sql("select current_user").query(String.class).single()).isEqualTo("app");
        assertThat(db.sql("""
                select count(*) from pg_class where relnamespace = 'public'::regnamespace and relkind in ('r', 'S')
                and pg_get_userbyid(relowner) = 'app'""").query(Integer.class).single()).isZero();
        assertThat(db.sql("""
                select distinct privilege_type from information_schema.table_privileges where grantee = 'app'""")
                .query(String.class).list()).containsExactlyInAnyOrder("SELECT", "INSERT");
        assertThat(db.sql("""
                select distinct table_name from information_schema.table_privileges where grantee = 'app'""")
                .query(String.class).list()).containsExactlyInAnyOrder("page", "sentence", "report", "question", "result",
                "search", "found_page", "asked_again");
        assertThat(db.sql("select rolsuper or rolcreaterole or rolcreatedb or rolbypassrls from pg_roles where rolname = 'app'")
                .query(Boolean.class).single()).isFalse();
    }

    /** Zero bytes go and half a letter is replaced, because Postgres has no place for them. Everything else stays as it was. */
    @Test
    void aPageWithStrangeLettersIsSavedLetterForLetter() {
        Page strange = new Page("https://a.example/1", "'; drop table page; --\0", "O'Neil \u202e", null,
                "First.\0 \"Second\"; line\r\nbreak. Pré {x} \\N ? :a. \u2028 $1 Third \ud83d\ude00.\n\nNo full stop");
        SavedPage saved = new Library(ledger).save(strange);
        assertThat(ledger.page(saved.id())).hasValue(saved);
        assertThat(saved.page().body()).isEqualTo(strange.body().replace("\0", ""));
        assertThat(saved.sentences()).hasSizeGreaterThan(3).last().isEqualTo("No full stop");

        SavedPage half = new Library(ledger).save(new Page("https://a.example/1", "\0", "A\ude00", null, "We met\ud83d. Fine \ud83d\ude00."));
        assertThat(ledger.page(half.id())).hasValue(half);
        assertThat(half.sentences()).as("no title is left: its address").containsExactly("https://a.example/1", "We met\ufffd.",
                "Fine \ud83d\ude00.");
    }

    @Test
    void whatTheLedgerRefusesSaysNoSql() {
        Recorded run = Recorded.of("film2-4b", "C3/0");
        int report = ledger.open(new Asked("SECRET?", "x", run.day(), Recorded.SINCE), List.of(run.question()));
        ledger.close(report, 1, new Result(Result.Ended.RUN_LIMIT, List.of(), List.of()));

        LedgerException twice = catchThrowableOfType(LedgerException.class, () -> ledger.close(report, 1,
                new Result(Result.Ended.SEARCHED, List.of("SECRET"), List.of())));
        assertThat(twice).hasMessage("the ledger refused a row: 23505 result_pkey").hasNoCause();
        assertThat(twice.isAway()).isFalse();
        assertThat(printed(twice)).doesNotContain("insert", "SECRET", "Key (");

        LedgerException atTheCommit = catchThrowableOfType(LedgerException.class, () -> ledger.close(
                ledger.open(new Asked("A?", "x", run.day(), Recorded.SINCE), List.of(run.question())), 1,
                new Result(Result.Ended.SEARCHED, List.of(), List.of())));
        assertThat(atTheCommit).hasMessage("the ledger refused a row: P0001").hasNoCause();
    }

    @Test
    void aLedgerThatIsAwaySaysNoPassword() {
        DriverManagerDataSource closed = new DriverManagerDataSource("jdbc:postgresql://app:FAKE-password@127.0.0.1:1/x",
                "app", "FAKE-password");
        DriverManagerDataSource wrong = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "app", "FAKE-password");
        for (DriverManagerDataSource source : List.of(closed, wrong)) {
            Ledger away = new PostgresLedger(JdbcClient.create(source), new JdbcTransactionManager(source));
            LedgerException failed = catchThrowableOfType(LedgerException.class, () -> away.report(1));
            assertThat(failed).hasNoCause();
            assertThat(printed(failed)).doesNotContain("FAKE", "jdbc:", "select");
        }
    }

    /** SQL text ends up in errors and in the server's log. */
    @Test
    void thePasswordMayHaveAnApostropheAndIsNeverInTheServersLog() throws Exception {
        String password = "ab'FAKE-password";
        try (PostgreSQLContainer empty = new PostgreSQLContainer(IMAGE).withDatabaseName(OWNER).withUsername(OWNER)
                .withPassword(OWNER).withCommand("postgres", "-c", "log_statement=all")) {
            empty.start();
            var flyway = Flyway.configure().dataSource(empty.getJdbcUrl(), OWNER, OWNER)
                    .placeholders(Map.of("appPassword", password));
            new LedgerConfig().hashedPassword().customize(flyway);
            flyway.load().migrate();
            try (Connection login = DriverManager.getConnection(empty.getJdbcUrl(), "app", password)) {
                assertThat(login.isValid(5)).isTrue();
            }
            assertThat(empty.getLogs()).contains("create role app", "SCRAM-SHA-256$").doesNotContain("FAKE");
        }
    }

    private static String printed(Throwable e) {
        StringWriter text = new StringWriter();
        e.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
