package com.agenticsystemdesign.multiagentcoordination.needs;

import com.agenticsystemdesign.multiagentcoordination.mill.Entry;
import com.agenticsystemdesign.multiagentcoordination.mill.Facts;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What somebody wrote down that she asks of one part. {@code toString} is how the report says it. */
public sealed interface Wish {

    /** What the entry lacks. Nothing: it has everything. */
    List<String> missing(Entry entry);

    /** @param loudness ANY, LOUD or NOT_LOUD; @param style ANY, or the style itself */
    record Music(String loudness, boolean dancing, String style) implements Wish {
        @Override
        public List<String> missing(Entry entry) {
            Facts.Music has = (Facts.Music) entry.facts();
            List<String> no = new ArrayList<>();
            check(loudness.equals("LOUD") && !has.loud(), "isn't loud", entry, no);
            check(loudness.equals("NOT_LOUD") && has.loud(), "is loud", entry, no);
            check(dancing && !has.dance(), "isn't for dancing", entry, no);
            check(!style.equals("ANY") && !style.equals(has.style()), "isn't " + style, entry, no);
            return no;
        }

        @Override
        public String toString() {
            return list(loudness.equals("ANY") ? "" : loudness.equals("LOUD") ? "loud" : "not loud",
                    dancing ? "for dancing" : "", style.equals("ANY") ? "" : style);
        }
    }

    record Supper(boolean vegan, boolean noNuts, boolean noGluten, boolean hot, boolean atTables) implements Wish {
        @Override
        public List<String> missing(Entry entry) {
            Facts.Supper has = (Facts.Supper) entry.facts();
            List<String> no = new ArrayList<>();
            check(vegan && !has.vegan(), "has nothing vegan", entry, no);
            check(noNuts && !has.nutFree(), "has nuts", entry, no);
            check(noGluten && !has.glutenFree(), "has gluten", entry, no);
            check(hot && !has.hot(), "is cold", entry, no);
            check(atTables && !has.seated(), "is eaten standing", entry, no);
            return no;
        }

        @Override
        public String toString() {
            return list(vegan ? "vegan dishes" : "", noNuts ? "no nuts" : "", noGluten ? "no gluten" : "",
                    hot ? "hot" : "", atTables ? "at tables" : "");
        }
    }

    record Games(int youngest, int oldest, boolean quiet) implements Wish {
        @Override
        public List<String> missing(Entry entry) {
            Facts.Games has = (Facts.Games) entry.facts();
            List<String> no = new ArrayList<>();
            check(youngest < has.youngest() || oldest > has.oldest(), "is for ages %d to %d, and the children are %d to %d"
                    .formatted(has.youngest(), has.oldest(), youngest, oldest), entry, no);
            check(quiet && !has.quiet(), "is noisy", entry, no);
            return no;
        }

        @Override
        public String toString() {
            return list("ages %d to %d".formatted(youngest, oldest), quiet ? "quiet" : "");
        }
    }

    private static void check(boolean lacks, String what, Entry entry, List<String> no) {
        if (lacks) {
            no.add(entry.name() + " " + what);
        }
    }

    private static String list(String... words) {
        return Stream.of(words).filter(word -> !word.isEmpty()).collect(Collectors.joining(", "));
    }
}
