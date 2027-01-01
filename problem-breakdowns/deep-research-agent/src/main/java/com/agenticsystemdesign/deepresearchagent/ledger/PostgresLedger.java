package com.agenticsystemdesign.deepresearchagent.ledger;

import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.research.Outcome;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.research.Row;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.sources.Found;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.core.NestedRuntimeException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The ledger in Postgres, with a login that may read and add. What has to hold whatever this class does
 * stands in {@code V1__ledger.sql}.
 */
@Repository
class PostgresLedger implements Ledger {

    private static final String PAGE = """
            select id, url, title, author, published, body,
                   array(select words from sentence where page = id order by nr) as sentences
            from page where\s""";

    private final JdbcClient db;
    private final TransactionTemplate transaction;

    PostgresLedger(JdbcClient db, PlatformTransactionManager transactions) {
        this.db = db;
        this.transaction = new TransactionTemplate(transactions);
    }

    // ── Pages ────────────────────────────────────────────────────────

    @Override
    public SavedPage save(Page page, List<String> sentences) {
        return inOneTransaction(() -> {
            int id = db.sql("insert into page (url, site, title, author, published, body) values (?, ?, ?, ?, ?, ?) returning id")
                    .params(page.url(), page.site(), page.title(), page.author()).param(page.published()).param(page.body())
                    .query(Integer.class).single();
            db.sql("insert into sentence (page, nr, words) select ?, nr, words from unnest(?::text[]) with ordinality as s (words, nr)")
                    .param(id).param(sentences.toArray(String[]::new)).update();
            return new SavedPage(id, page, sentences);
        });
    }

    @Override
    public Optional<SavedPage> page(int id) {
        return inOneTransaction(() -> db.sql(PAGE + "id = ?").param(id).query(PostgresLedger::savedPage).optional());
    }

    private static SavedPage savedPage(ResultSet row, int number) throws SQLException {
        Page page = new Page(row.getString("url"), row.getString("title"), row.getString("author"),
                row.getObject("published", LocalDate.class), row.getString("body"));
        return new SavedPage(row.getInt("id"), page, texts(row, "sentences"));
    }

    // ── Writing a report ─────────────────────────────────────────────

    @Override
    public int open(Asked asked, List<Question> list) {
        return inOneTransaction(() -> {
            int report = db.sql("insert into report (asks, sold, on_day, since) values (?, ?, ?, ?) returning id")
                    .params(asked.asks(), asked.sold(), asked.on(), asked.since()).query(Integer.class).single();
            int nr = 0;
            for (Question question : list) {
                db.sql("insert into question (report, nr, words, kind, holds) values (?, ?, ?, ?, ?)")
                        .params(report, ++nr, question.text(), question.kind().name())
                        .param(question.words().toArray(String[]::new)).update();
            }
            return report;
        });
    }

    @Override
    public void close(int report, int question, Result result) {
        inOneTransaction(() -> {
            db.sql("insert into result (report, question, ended) values (?, ?, ?)")
                    .params(report, question, result.ended().name()).update();
            int nr = 0;
            for (String words : result.searches()) {
                int search = ++nr;
                long brought = result.rows().stream().filter(row -> row.search() == search).count();
                db.sql("insert into search (report, question, nr, words, brought) values (?, ?, ?, ?, ?)")
                        .params(report, question, search, words, brought).update();
            }
            for (Row row : result.rows()) write(report, question, row);
            for (Row row : result.rows()) {
                int place = 0;
                for (AskedAgain asked : row.askedAgain()) {
                    db.sql("insert into asked_again (report, question, page, newer, word, sentence, nr) values (?, ?, ?, ?, ?, ?, ?)")
                            .params(report, question, row.page().id(), asked.newer().id(), asked.word().name())
                            .param(orNull(asked.sentence())).param(++place).update();
                }
            }
            return null;
        });
    }

    private void write(int report, int question, Row row) {
        Optional<Note> note = row.note();
        db.sql("""
                insert into found_page (report, question, page, search, outcome, answer, says, how, how_too, paid,
                                        found_by, sells, standing, because)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(report, question, row.page().id(), row.search(), row.outcome().name())
                .param(note.map(Note::answer).orElse(null)).param(note.map(Note::says).orElse(null))
                .param(note.map(Note::how).filter(how -> !how.isEmpty()).map(List::getFirst).orElse(null))
                .param(note.map(Note::how).filter(how -> how.size() > 1).map(List::getLast).orElse(null))
                .param(note.map(Note::paid).map(PostgresLedger::orNull).orElse(null))
                .param(note.map(one -> one.found().name()).orElse(null)).param(note.map(Note::sells).orElse(null))
                .param(row.standing().map(Standing::name).orElse(null))
                .param(row.because().map(SavedPage::id).orElse(null)).update();
    }

    private static Integer orNull(int sentence) {
        return sentence == 0 ? null : sentence;
    }

    // ── Reading it ───────────────────────────────────────────────────

    @Override
    public Optional<Written> report(int id) {
        return inOneTransaction(() -> db.sql("select asks, sold, on_day, since from report where id = ?").param(id)
                .query((row, n) -> new Asked(row.getString("asks"), row.getString("sold"),
                        row.getObject("on_day", LocalDate.class), row.getObject("since", LocalDate.class)))
                .optional().map(asked -> new Written(id, asked, list(id), results(id))));
    }

    private List<Question> list(int report) {
        return db.sql("select words, kind, holds from question where report = ? order by nr").param(report)
                .query((row, n) -> new Question(row.getString("words"), Kind.valueOf(row.getString("kind")),
                        texts(row, "holds"))).list();
    }

    /** What is finished. A question that is closed while this is read isn't in it yet. */
    private Map<Integer, Result> results(int report) {
        record Closed(int question, Ended ended) { }
        List<Closed> closed = db.sql("select question, ended from result where report = ? order by question").param(report)
                .query((row, n) -> new Closed(row.getInt("question"), Ended.valueOf(row.getString("ended")))).list();
        Map<Integer, SavedPage> pages = db.sql(PAGE + """
                id in (select page from found_page where report = ? union select newer from asked_again where report = ?)""")
                .params(report, report).query(PostgresLedger::savedPage).list().stream()
                .collect(Collectors.toMap(SavedPage::id, Function.identity()));
        Map<Integer, Result> results = new TreeMap<>();
        for (Closed one : closed) {
            List<String> searches = db.sql("select words from search where report = ? and question = ? order by nr")
                    .params(report, one.question()).query(String.class).list();
            results.put(one.question(), new Result(one.ended(), searches, rows(report, one.question(), pages)));
        }
        return results;
    }

    /** In the order in which they were fetched: a page's number only grows. */
    private List<Row> rows(int report, int question, Map<Integer, SavedPage> pages) {
        Map<Integer, List<AskedAgain>> asked = askedAgain(report, question, pages);
        return db.sql("select * from found_page where report = ? and question = ? order by page").params(report, question)
                .query((row, n) -> new Row(pages.get(row.getInt("page")), row.getInt("search"),
                        Outcome.valueOf(row.getString("outcome")), note(row),
                        asked.getOrDefault(row.getInt("page"), List.of()),
                        Optional.ofNullable(row.getString("standing")).map(Standing::valueOf),
                        Optional.ofNullable(row.getObject("because", Integer.class)).map(pages::get))).list();
    }

    private static Optional<Note> note(ResultSet row) throws SQLException {
        if (row.getString("answer") == null) return Optional.empty();
        List<Integer> how = Stream.of(row.getInt("how"), row.getInt("how_too")).filter(nr -> nr > 0).toList();
        return Optional.of(new Note(row.getString("answer"), row.getInt("says"), how, Found.valueOf(row.getString("found_by")),
                row.getBoolean("sells"), row.getInt("paid")));
    }

    /** By the page whose finding it is about, in the order in which they were asked. */
    private Map<Integer, List<AskedAgain>> askedAgain(int report, int question, Map<Integer, SavedPage> pages) {
        record About(int page, AskedAgain asked) { }
        return db.sql("select page, newer, word, sentence from asked_again where report = ? and question = ? order by nr")
                .params(report, question).query((row, n) -> new About(row.getInt("page"), new AskedAgain(
                        pages.get(row.getInt("newer")), Word.valueOf(row.getString("word")), row.getInt("sentence")))).list()
                .stream().collect(Collectors.groupingBy(About::page, Collectors.mapping(About::asked, Collectors.toList())));
    }

    private static List<String> texts(ResultSet row, String column) throws SQLException {
        return List.of((String[]) row.getArray(column).getArray());
    }

    private <T> T inOneTransaction(Supplier<T> work) {
        try {
            return transaction.execute(status -> work.get());
        } catch (NestedRuntimeException e) { // Spring's, for SQL and for transactions: both can quote a statement
            throw LedgerException.of(e);
        }
    }
}
