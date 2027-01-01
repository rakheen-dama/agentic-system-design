package com.agenticsystemdesign.deepresearchagent.library;

import com.agenticsystemdesign.deepresearchagent.ledger.Ledger;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A page is saved before any model reads it, and its sentences get their numbers from code. Whoever points at
 * a number later points at words that stand on the page, letter for letter.
 */
public final class Library {

    /**
     * Where a sentence ends: at its full stop, if something follows that could begin one, and at an empty
     * line. Not after a heading of one word ("Summary. We counted"), and not after Dr, Mr, Mrs, Ms or St. A
     * heading begins its line with a capital letter or a number: "break." can end a sentence of two lines.
     */
    private static final Pattern BETWEEN = Pattern.compile("(?mdU)"
            + "(?<=[.!?])(?!(?<=^[\\p{Lu}\\d]\\w{0,39}\\.) )(?<!\\b(?:Dr|Mrs?|Ms|St)\\.)[\"”]?\\s+(?=[\"“]?[A-Z0-9])"
            + "|\\n\\s*\\n");

    private static final Pattern HALF_A_LETTER = Pattern.compile("\\p{Cs}"); // one surrogate without the other

    private final Ledger ledger;

    public Library(Ledger ledger) {
        this.ledger = ledger;
    }

    public SavedPage save(Page fetched) {
        String title = clean(fetched.title());
        Page page = new Page(fetched.url(), title.isBlank() ? fetched.url() : title, clean(fetched.author()),
                fetched.published(), clean(fetched.body()));
        return ledger.save(page, sentences(page));
    }

    static List<String> sentences(Page page) {
        Stream<String> text = BETWEEN.splitAsStream(page.body()).filter(sentence -> !sentence.isBlank());
        return Stream.concat(Stream.of(page.title()), text).toList();
    }

    /** Postgres keeps no zero bytes and no half of a letter. Everything else stays as it was fetched. */
    private static String clean(String text) {
        return HALF_A_LETTER.matcher(text.replace("\0", "")).replaceAll("\ufffd");
    }
}
