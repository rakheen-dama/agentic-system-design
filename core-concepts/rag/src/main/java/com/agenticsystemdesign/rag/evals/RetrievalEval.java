package com.agenticsystemdesign.rag.evals;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.embed.Embedder;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import com.agenticsystemdesign.rag.retrieve.PreparedQuery;
import com.agenticsystemdesign.rag.retrieve.Reranker;
import com.agenticsystemdesign.rag.retrieve.Retrieval;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import com.agenticsystemdesign.rag.trace.Stages;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Runs every question of the eval set through every retrieval strategy and reports, per strategy, how often the
 * evidence an answer needs reached the prompt, and whether anything leaked past permissions. No model call: the
 * embedder and reranker run in the JVM and follow-ups use the set's standalone rewrites, so the numbers measure
 * retrieval and nothing else. Results go to {@code build/evals/} and the README.
 */
@Component
public class RetrievalEval {

    private final Directory directory;
    private final Embedder embedder;
    private final Retrieval retrieval;
    private final Reranker reranker;
    private final SearchOptions defaults;

    public RetrievalEval(Directory directory, Embedder embedder, Retrieval retrieval, Reranker reranker,
                         RagProperties props) {
        this.directory = directory;
        this.embedder = embedder;
        this.retrieval = retrieval;
        this.reranker = reranker;
        this.defaults = SearchOptions.defaults(props.retrieval());
    }

    public Report run(List<Strategy> strategies) {
        List<EvalQuestion> questions = EvalSet.load();
        List<Row> rows = new ArrayList<>();
        for (Strategy s : strategies) {
            rows.add(score(s, questions));
        }
        return new Report(Instant.now(), reranker.id(), embedder.modelId(), questions.size(), rows);
    }

    private Row score(Strategy strategy, List<EvalQuestion> questions) {
        SearchOptions options = strategy.options(defaults);
        int complete = 0;
        int needsMet = 0;
        int needsTotal = 0;
        long tokens = 0;
        long millis = 0;
        List<String> missed = new ArrayList<>();
        List<String> leaks = new ArrayList<>();
        for (EvalQuestion q : questions) {
            AccessScope scope = directory.scopeFor(q.user());
            String text = q.searchText();
            var query = new PreparedQuery(q.question(), text, q.standalone() != null,
                    options.vector() ? embedder.embedQuery(text) : null);
            Stages stages = new Stages();
            ContextSet context = retrieval.retrieve(scope, query, options, stages);
            List<Boolean> met = EvidenceCheck.needsMet(q, context.passages());
            int ok = (int) met.stream().filter(b -> b).count();
            needsMet += ok;
            needsTotal += met.size();
            List<String> leaked = EvidenceCheck.leaks(q, context.passages());
            leaked.forEach(doc -> leaks.add(q.id() + ":" + doc));
            if (ok == met.size() && leaked.isEmpty()) {
                complete++;
            } else {
                missed.add(q.id());
            }
            tokens += context.tokens();
            millis += stages.totalMillis();
        }
        int n = questions.size();
        return new Row(strategy.name(), complete, n, needsMet, needsTotal, leaks, missed, tokens / n, millis / n);
    }

    /** Writes the report as Markdown under {@code build/evals/} and returns the file. */
    public Path write(Report report) {
        try {
            Path dir = Path.of("build", "evals");
            Files.createDirectories(dir);
            Path file = dir.resolve("retrieval-" + report.at().toString().replace(':', '-') + ".md");
            Files.writeString(file, report.markdown());
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param complete     questions whose every needed passage reached the prompt (permission and out-of-corpus
     *                     questions need none, so they count as complete unless something leaked)
     * @param leaks        "question:doc" for each passage the user may not read; must always be empty
     * @param meanTokens   passage tokens per prompt
     * @param meanMillis   retrieval time per question (search, fuse, rerank, select)
     */
    public record Row(String strategy, int complete, int questions, int needsMet, int needsTotal, List<String> leaks,
                      List<String> missed, long meanTokens, long meanMillis) { }

    public record Report(Instant at, String reranker, String embedder, int questions, List<Row> rows) {

        public Row row(String strategy) {
            return rows.stream().filter(r -> r.strategy().equals(strategy)).findFirst().orElseThrow();
        }

        public String markdown() {
            StringBuilder md = new StringBuilder();
            md.append("Retrieval eval, ").append(at).append(": ").append(questions).append(" questions, embedder ")
                    .append(embedder).append(", reranker ").append(reranker).append(".\n\n")
                    .append("| Strategy | All evidence in prompt | Needed passages found | Leaks | Passage tokens | ms |\n")
                    .append("|---|---|---|---|---|---|\n");
            for (Row r : rows) {
                md.append("| ").append(r.strategy()).append(" | ").append(r.complete()).append("/").append(r.questions())
                        .append(" | ").append(r.needsMet()).append("/").append(r.needsTotal())
                        .append(" | ").append(r.leaks().size()).append(" | ").append(r.meanTokens())
                        .append(" | ").append(r.meanMillis()).append(" |\n");
            }
            md.append("\nMissed, per strategy:\n\n");
            for (Row r : rows) {
                md.append("- ").append(r.strategy().strip()).append(": ")
                        .append(r.missed().isEmpty() ? "none" : String.join(", ", r.missed())).append("\n");
            }
            return md.toString();
        }
    }
}
