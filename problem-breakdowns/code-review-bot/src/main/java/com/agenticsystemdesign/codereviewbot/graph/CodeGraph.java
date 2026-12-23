package com.agenticsystemdesign.codereviewbot.graph;

import com.agenticsystemdesign.codereviewbot.graph.FileFacts.Declaration;
import com.agenticsystemdesign.codereviewbot.graph.FileFacts.Reference;
import com.agenticsystemdesign.codereviewbot.snapshot.Lines;
import com.agenticsystemdesign.codereviewbot.snapshot.PinnedSnapshot;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.sql.Array;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The code graph in Postgres. A base revision is indexed once and shared; a pull request adds a small layer of its own
 * ({@link PullRequestOverlay}), and its head is read as that layer over the base.
 *
 * <p>Guarantee: no review changes what another one reads. A layer is written whole, in one transaction, and never
 * updated; its name holds the commits it was made from.
 */
@Component
public class CodeGraph {

    /** A place in the code: where a symbol is declared or used. */
    public record Place(String path, int line, String symbol, String kind) { }

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final TransactionTemplate tx;
    private final JavaIndexer indexer = new JavaIndexer();

    CodeGraph(JdbcClient jdbc, JdbcTemplate batch, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.tx = tx;
    }

    /** Indexes the base if this is its first review, and the pull request's layer over it. Safe to run again. */
    public void prepare(ReviewScope scope, PinnedSnapshot snapshot) {
        Map<String, String> baseSources = java(snapshot.files(Side.BASE));
        String base = baseLayer(scope);
        if (!exists(base)) {
            store(base, indexer.index(baseSources), Set.of());
        }
        String overlay = overlayLayer(scope);
        if (!exists(overlay)) {
            var pr = PullRequestOverlay.of(indexer, load(base), baseSources, java(snapshot.files(Side.HEAD)));
            store(overlay, pr.facts(), pr.replaced());
        }
    }

    /** Where the {@code name} written at this place is declared. */
    public List<Place> definitions(ReviewScope scope, Side side, String path, int line, String name) {
        return declarationsOf(scope, side, symbolsAt(scope, side, path, line, name));
    }

    /**
     * Where the {@code name} written at this place is used. A method counts together with the ones it overrides and
     * the ones that override it: a call through an interface is a use of each implementation.
     */
    public List<Place> references(ReviewScope scope, Side side, String path, int line, String name) {
        Set<String> family = new TreeSet<>(symbolsAt(scope, side, path, line, name));
        if (family.isEmpty()) {
            return List.of();
        }
        family.addAll(jdbc.sql(view(side, "graph_declarations", "unnest(overrides)") + " and symbol = any(:s)")
                .params(layers(scope)).param("s", array(family)).query(String.class).list());
        family.addAll(jdbc.sql(view(side, "graph_declarations", "symbol") + " and overrides && cast(:s as text[])")
                .params(layers(scope)).param("s", array(family)).query(String.class).list());
        return jdbc.sql(view(side, "graph_references", "distinct path, line, symbol, 'USE' as kind")
                        + " and symbol = any(:s) order by path, line")
                .params(layers(scope)).param("s", array(family)).query(Place.class).list();
    }

    private Set<String> symbolsAt(ReviewScope scope, Side side, String path, int line, String name) {
        Set<String> symbols = new TreeSet<>();
        for (String table : List.of("graph_references", "graph_declarations")) {
            symbols.addAll(jdbc.sql(view(side, table, "symbol") + " and path = :path and line = :line and name = :name")
                    .params(layers(scope)).param("path", path).param("line", line).param("name", name)
                    .query(String.class).list());
        }
        return symbols;
    }

    private List<Place> declarationsOf(ReviewScope scope, Side side, Set<String> symbols) {
        return jdbc.sql(view(side, "graph_declarations", "distinct path, line, symbol, kind")
                        + " and symbol = any(:s) order by path, line")
                .params(layers(scope)).param("s", array(symbols)).query(Place.class).list();
    }

    /** One revision's rows: the base layer's or, for the head, the overlay's and the base rows it doesn't replace. */
    private static String view(Side side, String table, String columns) {
        String rows = side == Side.BASE ? "(layer = :base and cast(:overlay as text) is not null)"
                : "(layer = :overlay or (layer = :base and path not in "
                        + "(select path from graph_replaced where layer = :overlay)))";
        return "select " + columns + " from " + table + " where " + rows;
    }

    private static Map<String, String> layers(ReviewScope scope) {
        return Map.of("base", baseLayer(scope), "overlay", overlayLayer(scope));
    }

    static String baseLayer(ReviewScope scope) {
        return "base:" + scope.repo() + "@" + scope.baseSha();
    }

    static String overlayLayer(ReviewScope scope) {
        return "pr:" + scope.repo() + "@" + scope.baseSha() + ".." + scope.headSha();
    }

    // ── Storage ──────────────────────────────────────────────────────────────

    private boolean exists(String layer) {
        return jdbc.sql("select exists (select 1 from graph_layers where layer = :l)").param("l", layer)
                .query(Boolean.class).single();
    }

    /** Two reviews may index one base at once: the second waits on the layer's key, then finds it written. */
    private void store(String layer, Map<String, FileFacts> facts, Set<String> replaced) {
        tx.executeWithoutResult(status -> {
            if (jdbc.sql("insert into graph_layers (layer) values (:l) on conflict do nothing").param("l", layer)
                    .update() == 0) {
                return;
            }
            insert("insert into graph_replaced values (?, ?)",
                    replaced.stream().map(path -> new Object[] {layer, path}).toList());
            insert("insert into graph_files values (?, ?, ?, ?)", facts.values().stream().map(f ->
                    new Object[] {layer, f.path(), array(f.dependsOn()), array(f.identifiers())}).toList());
            insert("insert into graph_declarations values (?, ?, ?, ?, ?, ?, ?)", facts.values().stream()
                    .flatMap(f -> f.declarations().stream().map(d -> new Object[] {layer, f.path(), d.symbol(),
                            d.name(), d.kind(), d.line(), array(d.overrides())})).toList());
            insert("insert into graph_references values (?, ?, ?, ?, ?)", facts.values().stream()
                    .flatMap(f -> f.references().stream().map(r -> new Object[] {layer, f.path(), r.symbol(),
                            r.name(), r.line()})).toList());
        });
    }

    private void insert(String sql, List<Object[]> rows) {
        batch.batchUpdate(sql, rows);
    }

    private Map<String, FileFacts> load(String layer) {
        Map<String, Set<Declaration>> declarations = new HashMap<>();
        jdbc.sql("select path, symbol, name, kind, line, overrides from graph_declarations where layer = :l")
                .param("l", layer).query((rs, n) -> declarations.computeIfAbsent(rs.getString(1), p -> new HashSet<>())
                        .add(new Declaration(rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5),
                                set(rs.getArray(6))))).list();
        Map<String, Set<Reference>> references = new HashMap<>();
        jdbc.sql("select path, symbol, name, line from graph_references where layer = :l")
                .param("l", layer).query((rs, n) -> references.computeIfAbsent(rs.getString(1), p -> new HashSet<>())
                        .add(new Reference(rs.getString(2), rs.getString(3), rs.getInt(4)))).list();
        Map<String, FileFacts> facts = new TreeMap<>();
        jdbc.sql("select path, depends_on, identifiers from graph_files where layer = :l").param("l", layer)
                .query((rs, n) -> new FileFacts(rs.getString(1), declarations.getOrDefault(rs.getString(1), Set.of()),
                        references.getOrDefault(rs.getString(1), Set.of()), set(rs.getArray(2)), set(rs.getArray(3))))
                .list().forEach(f -> facts.put(f.path(), f));
        return facts;
    }

    private static String[] array(Collection<String> values) {
        return values.toArray(String[]::new);
    }

    private static Set<String> set(Array array) throws SQLException {
        return Set.of((String[]) array.getArray());
    }

    private static Map<String, String> java(Map<String, String> files) {
        return files.entrySet().stream()
                .filter(e -> e.getKey().endsWith(".java") && !e.getKey().endsWith("module-info.java"))
                .collect(Collectors.toMap(Map.Entry::getKey, e -> String.join("\n", Lines.of(e.getValue())),
                        (a, b) -> a, TreeMap::new));     // so the compiler counts lines as git does
    }
}
