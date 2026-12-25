package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.gateway.Message;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import java.util.List;

/**
 * The prompt for each of the three texts: the catalogue entry, the two facts, and the text before it. Never the notes.
 *
 * <p>It takes any facts, checked or not, because {@link UngatedChain} needs it too. So it stays inside this package:
 * everybody else goes through {@link Steps}, which wants the checked types.
 */
final class TextPrompt {

    private static final String SYSTEM = "You write the texts that go next to objects in a small harbour museum, in "
            + "British English. You can't see the object. Use only the facts you are given: add no names, dates or "
            + "events, and say nothing about the object's condition, use or history that the facts don't say. Reply "
            + "with the text only.";

    private TextPrompt() { }

    /** @param textBefore what the step before wrote; null for the label */
    static ModelRequest request(TextKind kind, Exhibit exhibit, FactSheet facts, String textBefore) {
        String user = exhibit.catalogueEntry()
                + "\nMade by: " + facts.maker()
                + "\nMade in: " + facts.madeYear()
                + (textBefore == null ? "" : "\n\n" + kind.writtenFrom() + ":\n" + textBefore)
                + "\n\n" + kind.instruction();
        return new ModelRequest(kind.name(), List.of(Message.system(SYSTEM), Message.user(user)), List.of(), 250, false,
                null, 0.0);
    }

    static String repair(List<String> problems) {
        return "This text can't be used:\n- " + String.join("\n- ", problems) + "\nWrite it again.";
    }
}
