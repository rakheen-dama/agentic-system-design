package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.browser.Element;

/**
 * What each control on Applegarth's round is, decided by code before the driver hears of a press. A link is free (where
 * it leads is the wall's business), a "Cancel" button in a row that is on the list asks a person first, and anything
 * this record doesn't know is never pressed. It goes by the button's name; the guard ties that name to the press.
 */
public final class SiteRules {

    private static final String ON_THE_LIST = "On the list";

    /** What a press of one control needs. */
    public sealed interface Rule permits Free, Ask, Never { }

    public record Free() implements Rule { }

    /** @param rowAfter how the row reads once the press has worked */
    public record Ask(String rowAfter) implements Rule { }

    public record Never() implements Rule { }

    public Rule of(Element e) {
        if (e.role().equals("link")) {
            return new Free();
        }
        if (e.role().equals("button") && e.name().equals("Cancel") && e.row().endsWith(" | " + ON_THE_LIST)) {
            String before = e.row().substring(0, e.row().length() - ON_THE_LIST.length());
            return new Ask(before + "Cancelled");
        }
        return new Never();
    }
}
