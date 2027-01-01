package com.agenticsystemdesign.deepresearchagent.library;

import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.List;
import java.util.stream.Collectors;

/**
 * A page as it stands in the ledger.
 *
 * @param id        its number there: a page has a new one each time it is fetched
 * @param sentences as code cut them; number 1 is the title
 */
public record SavedPage(int id, Page page, List<String> sentences) {

    public SavedPage {
        sentences = List.copyOf(sentences);
    }

    /** The sentence with this number, or nothing if the page has no such sentence. */
    public String sentence(int nr) {
        return has(nr) ? sentences.get(nr - 1) : "";
    }

    /** These sentences, one after the other. */
    public String sentences(List<Integer> numbers) {
        return numbers.stream().map(this::sentence).collect(Collectors.joining(" "));
    }

    public boolean has(int nr) {
        return nr >= 1 && nr <= sentences.size();
    }
}
