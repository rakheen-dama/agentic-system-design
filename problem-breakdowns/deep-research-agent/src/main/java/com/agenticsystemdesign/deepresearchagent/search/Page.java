package com.agenticsystemdesign.deepresearchagent.search;

import java.net.URI;
import java.time.LocalDate;
import java.util.Locale;

/**
 * One page of the web. Somebody else wrote everything on it, its title, its author and its date too.
 *
 * @param published null if the page doesn't say
 */
public record Page(String url, String title, String author, LocalDate published, String body) {

    /** The house whose page it is: read from the address, in small letters, and never from the page. */
    public String site() {
        return siteOf(url);
    }

    /** What is searched, compared and measured: title and text. */
    public String text() {
        return title + ". " + body;
    }

    static String siteOf(String url) {
        return URI.create(url).getHost().toLowerCase(Locale.ROOT);
    }
}
