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

    /** So that a page still fits the reader's window, whatever its letters are. */
    private static final int LONGEST_PAGE = 12_000;

    /**
     * A full stop that ends no sentence: of a heading of one word ("Summary. We counted"), of a word that is
     * cut short ("approx. 30"), of a letter ("J. Hobb", "U.S. Navy"), and "No. 7". A heading begins its line
     * with a capital letter or a number: "break." can end a sentence of two lines.
     */
    private static final String ENDS_NOTHING = "(?!(?<=^[\\p{Lu}\\d]\\w{0,39}\\.) )"
            + "(?<!\\b(?:Dr|Mrs?|Ms|St|Prof|[Aa]pprox|[Cc]a|c|max|min|avg|est"
            + "|vs|e\\.g|i\\.e|\\p{Lu})\\.)"
            + "(?!(?<=\\b[Nn]o\\.)\\s+\\d)";

    /** A sentence ends where something follows that could begin one, and at an empty line. */
    private static final Pattern BETWEEN = Pattern.compile("(?mdU)"
            + "(?<=[.!?])" + ENDS_NOTHING + "[\"”]?\\s+(?=[\"“]?[A-Z0-9])|\\n\\s*\\n");

    private static final Pattern HALF_A_LETTER = Pattern.compile("\\p{Cs}"); // one surrogate without the other

    private final Ledger ledger;

    public Library(Ledger ledger) {
        this.ledger = ledger;
    }

    public SavedPage save(Page fetched) {
        String title = clean(fetched.title());
        Page page = new Page(fetched.url(), title.isBlank() ? fetched.url() : title, clean(fetched.author()),
                fetched.published(), clean(fetched.body()));
        return ledger.save(page, isTooLong(page) ? List.of(page.title()) : sentences(page));
    }

    /** Nobody reads it then, and nobody cuts it: it is saved with its title as the only sentence. */
    public static boolean isTooLong(Page page) {
        return page.text().length() > LONGEST_PAGE;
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
