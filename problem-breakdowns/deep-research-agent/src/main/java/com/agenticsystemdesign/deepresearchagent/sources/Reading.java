package com.agenticsystemdesign.deepresearchagent.sources;

import com.agenticsystemdesign.deepresearchagent.search.Page;

/**
 * What the reader wrote down about a page. Both passages were cut from the page by code. The answer is a number, YES, NO,
 * or OPEN if code couldn't tell which number it is.
 */
public record Reading(Page page, String answer, String says, String how, Found found, boolean sells,
                      boolean takenBack) {

    public boolean foundOut() { return found == Found.THIS_PAGE && !how.isBlank(); }

    boolean sameHouse(Reading other) { return page.site().equals(other.page.site()); }
}
