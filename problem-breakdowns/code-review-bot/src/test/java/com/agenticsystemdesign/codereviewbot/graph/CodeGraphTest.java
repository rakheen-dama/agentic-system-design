package com.agenticsystemdesign.codereviewbot.graph;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.support.World;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The bug is often in a file the diff never shows. The graph is how the bot finds that file. */
class CodeGraphTest {

    private static final String MAIN = "src/main/java/lane/marrow/";
    private final JavaIndexer indexer = new JavaIndexer();

    @Test
    void theCompilerTellsTwoFindMethodsApartWhereATextSearchCannot() {
        Map<String, String> sources = World.base();
        Map<String, FileFacts> graph = indexer.index(sources);

        assertThat(sources.entrySet().stream().filter(e -> e.getValue().contains(".find(")).map(Map.Entry::getKey))
                .containsExactlyInAnyOrder(MAIN + "plot/Allocation.java", MAIN + "waiting/WaitingList.java");
        assertThat(callers(graph, "lane.marrow.plot.PlotRegister#find(java.lang.String)"))
                .containsExactly(MAIN + "plot/Allocation.java:18");
        assertThat(callers(graph, "lane.marrow.member.MemberRegister#find(java.lang.String)"))
                .containsExactly(MAIN + "waiting/WaitingList.java:19", MAIN + "waiting/WaitingList.java:31");
    }

    @Test
    void aPullRequestReindexesOnlyWhatItAffectsAndLeavesTheSharedGraphAlone() {
        Map<String, String> before = World.base();
        Map<String, String> after = World.head("season-last-day");
        Map<String, FileFacts> base = indexer.index(before);
        Map<String, FileFacts> untouched = Map.copyOf(base);

        var overlay = PullRequestOverlay.of(indexer, base, before, after);

        assertThat(overlay.replaced()).containsExactlyInAnyOrder(MAIN + "season/Season.java",
                MAIN + "season/SeasonCalendar.java", MAIN + "rent/RentCalculator.java", MAIN + "rent/InvoiceRun.java");
        assertThat(overlay.over(base)).isEqualTo(indexer.index(after));
        assertThat(base).isEqualTo(untouched);
        // end() has no source of its own: it is declared on its record component's line, the one the diff points at
        assertThat(overlay.facts().get(MAIN + "season/Season.java").declarations())
                .anyMatch(d -> d.symbol().equals("lane.marrow.season.Season#end()") && d.line() == 7);
        assertThat(callers(overlay.over(base), "lane.marrow.season.Season#end()"))
                .containsExactly(MAIN + "rent/RentCalculator.java:19", MAIN + "season/SeasonCalendar.java:16");
    }

    static List<String> callers(Map<String, FileFacts> graph, String symbol) {
        return graph.values().stream().flatMap(f -> f.references().stream()
                .filter(r -> r.symbol().equals(symbol)).map(r -> f.path() + ":" + r.line())).sorted().toList();
    }
}
