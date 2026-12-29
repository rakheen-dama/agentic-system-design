package com.agenticsystemdesign.codeexecution.analyst;

import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.util.List;

/**
 * What Ines gets for one question.
 *
 * @param text  what a program printed, a query returned or the model said, or null
 * @param tries the programs or queries behind it, the last one last
 * @param reads for {@link Kind#SAID}, what was read; else each try has its own
 */
public record Answer(Kind kind, String text, String noun, List<Attempt> tries, Reads reads) {

    public enum Kind {
        /** By a program or a query. Nobody has checked it. */
        PRINTED,
        /** By the model itself, after it had read the rows. */
        SAID,
        CANT_TELL,
        /** Docker isn't there, so no program ran. */
        NO_SANDBOX,
        NONE
    }

    public Answer {
        tries = List.copyOf(tries);
    }

    public static Answer said(String text, Reads reads) {
        return new Answer(text.isBlank() ? Kind.NONE : Kind.SAID, text, "answer", List.of(), reads);
    }

    static Answer of(Kind kind, String text, Language language, List<Attempt> tries) {
        return new Answer(kind, text, language.noun(), tries, Reads.NONE);
    }
}
