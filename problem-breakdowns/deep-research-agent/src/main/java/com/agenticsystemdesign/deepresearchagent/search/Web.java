package com.agenticsystemdesign.deepresearchagent.search;

import java.time.LocalDate;
import java.util.List;

/** Search and open, nothing else. In production: a search provider, and a fetcher with a browser. */
public interface Web {

    /** The best pages for these words, the best first. */
    List<Hit> search(String words, int most);

    /** The same, but only pages of this site that are newer than that day. */
    List<Hit> search(String words, int most, String site, LocalDate after);

    /** The whole page at an address that a search brought. */
    Page open(String url);

    /**
     * What a list of results shows of a page.
     *
     * @param beginning the first 110 letters of its text
     */
    record Hit(String url, String title, LocalDate published, String beginning) {

        public String site() {
            return Page.siteOf(url);
        }
    }
}
