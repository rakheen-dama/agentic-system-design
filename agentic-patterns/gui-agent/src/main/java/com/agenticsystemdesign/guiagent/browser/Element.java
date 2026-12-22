package com.agenticsystemdesign.guiagent.browser;

import java.util.Objects;

/**
 * One thing on the page as the agent is shown it, and as the guard in the page compares it at the press: the page's
 * heading, what the element is and says, and its row. All four come from one function in the page ({@code identity}
 * in {@code guard.ts}), so what the model reads and what the press checks can't drift apart.
 *
 * @param number null for a plain row: it can be read, not pressed
 */
public record Element(Integer number, String page, String role, String name, String row) {

    /** The same element as the agent was shown it, whatever its number: what an approval is bound to. */
    public boolean reads(Element other) {
        return page.equals(other.page) && role.equals(other.role) && name.equals(other.name) && row.equals(other.row);
    }

    public boolean pressable() {
        return Objects.nonNull(number);
    }
}
