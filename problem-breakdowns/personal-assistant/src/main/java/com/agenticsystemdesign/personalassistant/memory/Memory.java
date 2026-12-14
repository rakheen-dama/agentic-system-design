package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Component 11: one user's memory in their own database (opened from the cell, {@link Memories#of}: no other user's
 * notes are reachable). Guarantees: {@link #profile()} is the current facts only ({@code valid_to is null}; a change
 * keeps the old row as history), and {@link #search} returns short excerpts with each note's date and source task,
 * found by words and by meaning, within the dates asked for.
 *
 * <p>Search runs two candidate lists in Postgres, full text ({@code tsvector}) and cosine distance on the note's
 * embedding (pgvector), both filtered by date, and fuses them with {@link Rrf}. Names ("Trattoria Verde") are found by
 * words; "that Italian place we liked" by meaning. The write methods are used by the memory workflow's activities
 * (its single writer) and by {@link Memories#seed}.
 */
public class Memory {

    /** A current profile fact: loaded into every call. */
    public record ProfileFact(String key, String value) { }

    /** A note found by a search: an excerpt, its date and where it came from (the agent may read the source task). */
    public record NoteHit(long noteId, String title, String excerpt, LocalDate happenedOn, String sourceTaskId) { }

    record Note(long noteId, String title, String body, LocalDate happenedOn, String sourceTaskId) { }

    record Fact(long factId, String key, String value, boolean current) { }

    private static final int EXCERPT_CHARS = 240;

    private static final String DATES = """
            (cast(:from as date) is null or happened_on >= cast(:from as date))
            and (cast(:to as date) is null or happened_on <= cast(:to as date))""";

    // websearch_to_tsquery never fails on raw input but ANDs the words, and a search rarely uses every word of a
    // note: OR-ing them lets ts_rank_cd reward the notes that match more of them.
    private static final String TEXT_SEARCH = """
            select note_id from notes,
                 (select replace(websearch_to_tsquery('english', :query)::text, ' & ', ' | ')::tsquery as q) words
            where search @@ words.q and %s
            order by ts_rank_cd(search, words.q) desc, note_id
            limit :limit""".formatted(DATES);

    private static final String VECTOR_SEARCH = """
            select note_id from notes
            where embedding is not null and %s
            order by embedding <=> cast(:vector as vector), note_id
            limit :limit""".formatted(DATES);

    private final Cell cell;
    private final Embedder embedder;
    private final int candidates;

    Memory(Cell cell, Embedder embedder, int candidates) {
        this.cell = cell;
        this.embedder = embedder;
        this.candidates = candidates;
    }

    /** The current profile (small, budgeted). */
    public List<ProfileFact> profile() {
        return jdbc().sql("select key, value from profile_facts where valid_to is null order by key")
                .query(ProfileFact.class).list();
    }

    /** Notes matching {@code query} by words or meaning, best first; {@code from} and {@code to} inclusive, or null. */
    public List<NoteHit> search(String query, LocalDate from, LocalDate to, int k) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("search_memory needs a query");
        }
        List<Long> text = jdbc().sql(TEXT_SEARCH).param("query", query).param("from", from).param("to", to)
                .param("limit", candidates).query(Long.class).list();
        List<Long> vector = jdbc().sql(VECTOR_SEARCH).param("vector", Embedder.literal(embedder.query(query)))
                .param("from", from).param("to", to).param("limit", candidates).query(Long.class).list();
        List<Long> best = Rrf.fuse(text, vector).stream().limit(Math.max(k, 0)).toList();
        if (best.isEmpty()) {
            return List.of();
        }
        Map<Long, Note> notes = jdbc().sql("select * from notes where note_id in (:ids)").param("ids", best)
                .query(Note.class).list().stream().collect(Collectors.toMap(Note::noteId, Function.identity()));
        return best.stream().map(notes::get).map(n -> new NoteHit(n.noteId(), n.title(), excerpt(n.body()),
                n.happenedOn(), n.sourceTaskId())).toList();
    }

    /** Every note, newest first: what {@code GET /memory} shows the user. */
    List<Note> notes() {
        return jdbc().sql("select * from notes order by happened_on desc nulls last, note_id desc")
                .query(Note.class).list();
    }

    // ── Writes: the memory workflow's activities (its single writer) and seeding ───────────────────────────────

    /** Closes the key's current row, if any, and opens one with the new value: history kept, one current row. */
    void setFact(String key, String value, String evidence, String sourceTaskId) {
        jdbc().sql("update profile_facts set valid_to = now() where key = :k and valid_to is null")
                .param("k", key).update();
        jdbc().sql("""
                        insert into profile_facts (key, value, evidence, source_task_id, tokens)
                        values (:k, :v, :e, :t, :n)""")
                .param("k", key).param("v", value).param("e", evidence).param("t", sourceTaskId)
                .param("n", ProfileRules.tokens(key, value)).update();
    }

    void addNote(String title, String body, LocalDate happenedOn, String sourceTaskId, float[] embedding) {
        jdbc().sql("""
                        insert into notes (title, body, happened_on, source_task_id, embedding)
                        values (:title, :body, :d, :t, cast(:v as vector))""")
                .param("title", title).param("body", body).param("d", happenedOn).param("t", sourceTaskId)
                .param("v", Embedder.literal(embedding)).update();
    }

    /** Every profile row, current and past. */
    List<Fact> facts() {
        return jdbc().sql("select fact_id, key, value, valid_to is null as current from profile_facts")
                .query(Fact.class).list();
    }

    /** Notes a forget reaches: a full-text match (all the request's words), or an embedding within similarity. */
    List<Note> notesMatching(String what, float[] request, double similarity) {
        return jdbc().sql("""
                        select * from notes
                        where search @@ websearch_to_tsquery('english', :what)
                           or 1 - (embedding <=> cast(:v as vector)) >= :s""")
                .param("what", what).param("v", Embedder.literal(request)).param("s", similarity)
                .query(Note.class).list();
    }

    /** Deletes a whole key (every row: forgetting means gone) and tombstones it. */
    void forgetKey(String key, String text) {
        jdbc().sql("delete from profile_facts where key = :k").param("k", key).update();
        tombstone(key, embedder.passage(text));
    }

    void forgetFact(long factId, String text) {
        jdbc().sql("delete from profile_facts where fact_id = :id").param("id", factId).update();
        tombstone(null, embedder.passage(text));
    }

    /** Deletes the note; its tombstone keeps the note's own embedding, so the same note can't come back. */
    void forgetNote(long noteId) {
        jdbc().sql("""
                        insert into tombstones (text, embedding)
                        select '(forgotten)', embedding from notes where note_id = :id""")
                .param("id", noteId).update();
        jdbc().sql("delete from notes where note_id = :id").param("id", noteId).update();
    }

    /** Serialises the memory's writers (a job's writes, a forget) in this user's database, until the transaction ends. */
    void lockForWrites() {
        jdbc().sql("select pg_advisory_xact_lock(1)").query(Object.class).single();
    }

    /** The text itself isn't kept (forgetting means gone): the key and the embedding are enough to refuse it. */
    void tombstone(String profileKey, float[] embedding) {
        jdbc().sql("insert into tombstones (profile_key, text, embedding) values (:k, '(forgotten)', cast(:v as vector))")
                .param("k", profileKey).param("v", Embedder.literal(embedding)).update();
    }

    List<ForgetFilter.Tombstone> tombstones() {
        return jdbc().sql("select profile_key, embedding::text from tombstones")
                .query((rs, n) -> new ForgetFilter.Tombstone(rs.getString(1), Embedder.parse(rs.getString(2))))
                .list();
    }

    private JdbcClient jdbc() {
        return cell.jdbc();
    }

    private static String excerpt(String body) {
        return body.length() <= EXCERPT_CHARS ? body : body.substring(0, EXCERPT_CHARS - 1).strip() + "…";
    }
}
