package com.agenticsystemdesign.codereviewbot.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.gateway.ToolCall;
import com.agenticsystemdesign.codereviewbot.graph.CodeGraph;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import com.agenticsystemdesign.codereviewbot.support.World;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The model looks around with read-only tools that can only see the review's own two commits. */
class ReadOnlyToolsTest extends ReviewTestSupport {

    private static final String MAIN = "src/main/java/lane/marrow/";

    @Autowired ReadTools tools;
    @Autowired CodeGraph graph;
    @Autowired ShownCode shown;

    @Test
    void fromTheChangedLineTheModelReachesTheCallerTheDiffNeverShows() {
        ReviewScope scope = review("rev-callers");

        var uses = call(scope, "find_references", "{\"path\":\"" + MAIN + "season/Season.java\",\"line\":7,\"name\":\"end\"}");
        assertThat(uses.ok()).isTrue();
        assertThat(uses.text()).contains("HEAD " + MAIN + "rent/RentCalculator.java\n   19|         long days");

        // the harness, not the model, keeps the record of what was shown
        assertThat(shown.covers(scope.reviewId(), "reviewer", Side.HEAD, MAIN + "rent/RentCalculator.java", 19, 19)).isTrue();
        assertThat(shown.covers(scope.reviewId(), "reviewer", Side.HEAD, MAIN + "rent/RentCalculator.java", 17, 19)).isFalse();
        call(scope, "read_file", "{\"path\":\"" + MAIN + "rent/RentCalculator.java\",\"start_line\":17,\"end_line\":18}");
        assertThat(shown.covers(scope.reviewId(), "reviewer", Side.HEAD, MAIN + "rent/RentCalculator.java", 17, 19)).isTrue();

        // both revisions can be read, by name only
        String file = "{\"path\":\"" + MAIN + "season/Season.java\",\"start_line\":10,\"end_line\":10,\"revision\":\"%s\"}";
        assertThat(call(scope, "read_file", file.formatted("BASE")).text()).contains("Month.NOVEMBER, 1");
        assertThat(call(scope, "read_file", file.formatted("HEAD")).text()).contains("Month.OCTOBER, 31");
    }

    @Test
    void anotherRepositoryAnotherCommitAndAWriteAreAllOutOfReach() {
        ReviewScope scope = review("rev-reach");
        String secret = git.commit("marrow-lane/accounts", null, "Private", Map.of("bank.txt", "sort code 00-00-00"));

        assertThat(call(scope, "read_file", "{\"path\":\"bank.txt\",\"repo\":\"marrow-lane/accounts\"}").ok()).isFalse();
        assertThat(call(scope, "read_file", "{\"path\":\"bank.txt\",\"revision\":\"" + secret + "\"}").ok()).isFalse();
        assertThat(call(scope, "read_file", "{\"path\":\"../accounts.git/HEAD\"}").ok()).isFalse();
        assertThat(call(scope, "search_code", "{\"query\":\"sort code\"}").text()).isEqualTo("No line contains that text.");
        assertThat(call(scope, "write_file", "{\"path\":\"a\",\"text\":\"b\"}").ok()).isFalse();
        assertThat(call(scope, "read_file", "{\"path\":").ok()).isFalse();   // garbled: told, not thrown
    }

    private ReadTools.Result call(ReviewScope scope, String tool, String arguments) {
        return tools.run(scope, "reviewer", new ToolCall("c1", tool, arguments));
    }

    private ReviewScope review(String id) {
        String repo = "marrow-lane/allotments";
        String base = git.commit(repo, null, "Open the lane", World.base());
        String head = git.commit(repo, base, "Season ends on its last day", World.head("season-last-day"));
        jdbc.sql("""
                        insert into reviews (id, repo, pr_number, requester, base_sha, head_sha, version)
                        values (:i, :r, 1, 'dev', :b, :h, 'scripted')""")
                .param("i", id).param("r", repo).param("b", base).param("h", head).update();
        var scope = new ReviewScope(id, repo, base, head);
        try (var snapshot = git.pin(repo, base, head)) {
            graph.prepare(scope, snapshot);
            graph.prepare(scope, snapshot);   // a retried step finds the layers it wrote
        }
        return scope;
    }
}
