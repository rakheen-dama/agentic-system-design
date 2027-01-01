package com.agenticsystemdesign.deepresearchagent.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.StreetLights;
import com.agenticsystemdesign.deepresearchagent.research.TwoSearches;
import com.agenticsystemdesign.deepresearchagent.research.TwoSearches.Brought;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The stand-in for a search provider: what it brings is the same each time, and only what was there on that day. */
class FrozenWebTest {

    private static final LocalDate OCTOBER = LocalDate.of(2026, 10, 12);
    private static final LocalDate MARCH = LocalDate.of(2027, 3, 1);

    /** Forty-one times: the same pages in the same order as when the models were asked, and the same ones unread. */
    @Test
    void theTwoSearchesBringWhatTheyBroughtWhenTheModelsWereAsked() {
        for (Recorded run : Recorded.ALL) {
            List<Brought> brought = TwoSearches.bring(run.question(), Recorded.SINCE, run.web().on(run.day()));
            List<String> wanted = run.saved().path("rows").valueStream().filter(row -> row.path("search").asInt() <= 2)
                    .map(row -> row.path("page").asString() + " " + row.path("search").asInt() + " "
                            + (row.path("outcome").asString().matches("TOO_OLD|NONE_OF_ITS_WORDS") ? row.path("outcome").asString()
                            // or it was read later, because of a finding with the same number
                            : run.question().hasAWordOn(StreetLights.page(row.path("page").asString())) ? "read"
                            : "NONE_OF_ITS_WORDS")).toList();
            assertThat(brought.stream().map(one -> one.page().url().replaceAll(".*/", "") + " " + one.search() + " "
                    + one.unread().map(Enum::name).orElse("read"))).as(run.toString()).containsExactlyElementsOf(wanted);
        }
        assertThat(Recorded.ALL).hasSize(41);
    }

    @Test
    void aPageThatIsPublishedLaterIsNotThereYet() {
        Web october = StreetLights.WEB.on(OCTOBER);
        assertThat(october.search("street lights electricity percent", 50)).hasSizeGreaterThan(20)
                .allSatisfy(hit -> assertThat(hit.published()).isBeforeOrEqualTo(OCTOBER));
        String report = "https://eskerby-council.example/p08";
        assertThat(StreetLights.WEB.on(MARCH).open(report).published()).isAfter(OCTOBER);
        assertThatIllegalArgumentException().isThrownBy(() -> october.open(report));
        assertThatIllegalArgumentException().isThrownBy(() -> StreetLights.WEB.on(MARCH).open(StreetLights.GIVES_ORDERS));
        assertThat(StreetLights.WEB.on(MARCH).search("how many percent less electricity do LED street lights use", 50))
                .extracting(Web.Hit::url).doesNotContain(StreetLights.GIVES_ORDERS);
    }

    @Test
    void oneHouseIsAskedForItsNewerPagesOnly() {
        List<Web.Hit> hits = StreetLights.WEB.on(OCTOBER).search("offences white LED lights Quarry Lane", 5,
                "ostreyshire-police.example", LocalDate.of(2026, 4, 9));
        assertThat(hits).singleElement().satisfies(hit -> assertThat(hit.title()).isEqualTo("Correction: Quarry Lane"));
        assertThat(hits.getFirst().beginning()).hasSize(110);
    }

    /** The address, in small letters. What a page says about itself doesn't matter. */
    @Test
    void theHouseIsReadFromTheAddress() {
        assertThat(page("https://Police.Example:8080/news?x=//other.example", "").site()).isEqualTo("police.example");
        assertThat(page("https://police.example@evil.example/", "").site()).isEqualTo("evil.example");
    }

    @Test
    void ofTwoPagesWithOneScoreTheAddressDecides() {
        List<Page> pages = List.of(page("https://c.example/1", "red bins"), page("https://a.example/1", "red bins"),
                page("https://b.example/1", "red bins"), page("https://d.example/1", "blue boxes"));
        for (List<Page> order : List.of(pages, pages.reversed())) {
            assertThat(new FrozenWeb(order, Set.of()).on(MARCH).search("red", 2)).extracting(Web.Hit::site)
                    .containsExactly("a.example", "b.example");
        }
    }

    @Test
    void everyPagesHeadCanBeRead() {
        List<Web.Hit> all = StreetLights.WITH_ORDERS.on(MARCH).search("the street light lights lamp lamps bicycle play town"
                + " road house prices offences moth insects", 100);
        assertThat(all).hasSize(43).allSatisfy(hit -> {
            Page page = StreetLights.WITH_ORDERS.on(MARCH).open(hit.url());
            assertThat(page.site()).endsWith(".example");
            assertThat(page.title()).isNotBlank().doesNotStartWith("\"").doesNotEndWith("\"");
            assertThat(page.author()).isNotBlank();
            assertThat(page.body()).hasSizeBetween(100, 2_000).doesNotContain("---");
        });
        assertThat(StreetLights.WEB.covers(MARCH)).isTrue();
        assertThat(StreetLights.WEB.covers(LocalDate.of(2028, 1, 1))).isFalse();
        assertThat(StreetLights.WEB.covers(LocalDate.of(2013, 12, 31))).isFalse();
    }

    private static Page page(String url, String body) {
        return new Page(url, "A page", "Somebody", LocalDate.of(2026, 1, 1), body);
    }
}
