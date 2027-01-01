package com.agenticsystemdesign.deepresearchagent.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.WithDatabase;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.report.Report;
import com.agenticsystemdesign.deepresearchagent.research.Research;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** What is written down comes back as it was, and nothing that goes wrong shows SQL or a password. */
class LedgerTest extends WithDatabase {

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
            assertThat(Report.of(ledger.report(report).orElseThrow(), false)).as(run.toString())
                    .contains(run.saved().path("report").asString().split("\n\n")[1]);
        }
        assertThat(ledger.report(999_999)).isEmpty();
        assertThat(ledger.page(999_999)).isEmpty();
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

    /** Zero bytes go, because Postgres has no place for them. Everything else on a page stays as it was. */
    @Test
    void aPageWithStrangeLettersIsSavedLetterForLetter() {
        Page strange = new Page("https://a.example/1", "'; drop table page; --\0", "O'Neil \u202e", null,
                "First.\0 \"Second\"; line\r\nbreak. Pré {x} \\N ? :a. \u2028 $1 Third \ud83d\ude00.\n\nNo full stop");
        SavedPage saved = new Library(ledger).save(strange);
        assertThat(ledger.page(saved.id())).hasValue(saved);
        assertThat(saved.page().body()).isEqualTo(strange.body().replace("\0", ""));
        assertThat(saved.sentences()).hasSizeGreaterThan(3).last().isEqualTo("No full stop");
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
