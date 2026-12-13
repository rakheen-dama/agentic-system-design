package com.agenticsystemdesign.rag.retrieve;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.access.UnknownUserException;
import com.agenticsystemdesign.rag.budget.RunBudget;
import com.agenticsystemdesign.rag.ingest.Scheme;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The demo's lens on retrieval: {@code POST /search} runs the pipeline without an answer and shows every step
 * (the search text, both lists, the final ranking, the passages, the timings), so two strategies can be compared
 * on the same question. Identity is the {@code X-User} header, resolved by the directory on every request (the
 * app only listens on loopback: README, "Laptop vs production"). The history is the client's here: this endpoint
 * only searches, and the rewrite can change what is searched, never who may read it.
 */
@RestController
class SearchController {

    private final Directory directory;
    private final QueryPreparer preparer;
    private final Retrieval retrieval;
    private final RunBudget budget;
    private final RagProperties props;

    SearchController(Directory directory, QueryPreparer preparer, Retrieval retrieval, RunBudget budget,
                     RagProperties props) {
        this.directory = directory;
        this.preparer = preparer;
        this.retrieval = retrieval;
        this.budget = budget;
        this.props = props;
    }

    @PostMapping("/search")
    Result search(@RequestHeader("X-User") String user, @RequestBody Query body) {
        AccessScope scope = directory.scopeFor(user);
        SearchOptions defaults = SearchOptions.defaults(props.retrieval());
        SearchOptions options = body.options() == null ? defaults : body.options().over(defaults);
        List<Turn> history = body.history() == null ? List.of() : body.history().stream().map(TurnBody::toTurn)
                .toList();
        String runId = "search-" + UUID.randomUUID();
        budget.open(runId, null, null);
        Stages stages = new Stages();
        PreparedQuery query = preparer.prepare(runId, body.question(), history, options, stages);
        ContextSet context = retrieval.retrieve(scope, query, options, stages);
        return Result.of(scope, query, context, stages);
    }

    @ExceptionHandler(UnknownUserException.class)
    ProblemDetail unknownUser(UnknownUserException e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
        p.setTitle("unknown-user");
        return p;
    }

    record Query(String question, List<TurnBody> history, Options options) { }

    record TurnBody(String role, String text) {

        Turn toTurn() {
            if (role == null || text == null) {
                throw new IllegalArgumentException("each history turn needs a role (user or assistant) and a text");
            }
            return new Turn(Turn.Role.valueOf(role.toUpperCase(Locale.ROOT)), text);
        }
    }

    /** Any option left out keeps its default, so a demo request names only what it switches. */
    record Options(String scheme, Boolean keyword, Boolean vector, String enrichment, Boolean rewrite,
                   Boolean rerank, Integer topK, Integer candidates, Integer passageBudgetTokens,
                   Boolean expandParents) {

        SearchOptions over(SearchOptions d) {
            return new SearchOptions(
                    scheme == null ? d.scheme() : Scheme.of(scheme),
                    Objects.requireNonNullElse(keyword, d.keyword()),
                    Objects.requireNonNullElse(vector, d.vector()),
                    enrichment == null ? d.enrichment()
                            : SearchOptions.Enrichment.valueOf(enrichment.toUpperCase(Locale.ROOT)),
                    Objects.requireNonNullElse(rewrite, d.rewrite()),
                    Objects.requireNonNullElse(rerank, d.rerank()),
                    Objects.requireNonNullElse(candidates, d.candidates()),
                    Objects.requireNonNullElse(topK, d.topK()),
                    Objects.requireNonNullElse(passageBudgetTokens, d.passageBudgetTokens()),
                    Objects.requireNonNullElse(expandParents, d.expandParents()));
        }
    }

    record Result(String user, String question, String searchText, boolean rewritten, List<Hit> keyword,
                  List<Hit> vector, List<Hit> ranking, List<PassageView> passages, int tokens, int budgetTokens,
                  List<Hit> cut, List<Stages.Stage> stages) {

        static Result of(AccessScope scope, PreparedQuery q, ContextSet c, Stages stages) {
            return new Result(scope.toString(), q.question(), q.searchText(), q.rewritten(),
                    byRank(c.ranked(), Candidate::keywordRank), byRank(c.ranked(), Candidate::vectorRank),
                    hits(c.ranked()), c.passages().stream().map(PassageView::of).toList(), c.tokens(),
                    c.budgetTokens(), hits(c.cut()), stages.list());
        }

        /** One search's list as it reached fusion's top candidates, in that search's own order. */
        private static List<Hit> byRank(List<Candidate> ranked, Function<Candidate, Integer> rank) {
            return hits(ranked.stream().filter(c -> rank.apply(c) != null)
                    .sorted(Comparator.comparing(rank)).toList());
        }

        private static List<Hit> hits(List<Candidate> candidates) {
            return candidates.stream().map(Hit::of).toList();
        }
    }

    record Hit(long chunkId, String docId, String heading, Integer keywordRank, Integer vectorRank,
               double fusedScore, Double rerankScore) {

        static Hit of(Candidate c) {
            return new Hit(c.chunkId(), c.docId(), c.heading(), c.keywordRank(), c.vectorRank(), c.fusedScore(),
                    c.rerankScore());
        }
    }

    /** With its text: the asker may read every passage here, and the demo checks what reached the prompt. */
    record PassageView(String label, String docId, long revision, String heading, int tokens,
                       List<Long> matchedChunkIds, String text) {

        static PassageView of(Passage p) {
            return new PassageView(p.label(), p.docId(), p.revision(), p.heading(), p.tokens(),
                    p.matchedChunkIds(), p.text());
        }
    }
}
