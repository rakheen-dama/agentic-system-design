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
     * line. Not after a heading of one word ("Summary. We counted"), and not after Dr, Mr, Mrs, Ms or St.
     */
    private static final Pattern BETWEEN = Pattern.compile("(?mdU)"
            + "(?<=[.!?])(?!(?<=^\\w{1,40}\\.) )(?<!\\b(?:Dr|Mrs?|Ms|St)\\.)[\"”]?\\s+(?=[\"“]?[A-Z0-9])"
            + "|\\n\\s*\\n");

    private final Ledger ledger;

    public Library(Ledger ledger) {
        this.ledger = ledger;
    }

    public SavedPage save(Page fetched) {
        String title = fetched.title().isBlank() ? fetched.url() : clean(fetched.title());
        Page page = new Page(fetched.url(), title, clean(fetched.author()), fetched.published(),
                clean(fetched.body()));
        return ledger.save(page, sentences(page));
    }

    static List<String> sentences(Page page) {
        Stream<String> text = BETWEEN.splitAsStream(page.body()).filter(sentence -> !sentence.isBlank());
        return Stream.concat(Stream.of(page.title()), text).toList();
    }

    /** Postgres keeps no zero bytes. Everything else stays as it was fetched. */
    private static String clean(String text) {
        return text.replace("\0", "");
    }
}
