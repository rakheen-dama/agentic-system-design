package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The sentences that the figures' owners have agreed to. A question is one of them word for word, or it isn't: "are
 * going to take" is similar to "take", and means something else.
 */
final class Wordings {

    private static final Pattern SLOT = Pattern.compile("\\{(\\w+)}");
    private static final Pattern OPTIONAL = Pattern.compile("\\[([^\\[\\]]*)] ?");
    /** Any other character counts: "takings ≠ Ferry Road" isn't "takings Ferry Road". */
    private static final Pattern PUNCTUATION = Pattern.compile("[.,?!\"“”]|(?<!\\p{L})['‘’]|['‘’](?!\\p{L})");
    private static final String MARK = Found.GAP.strip();
    private static final Pattern BEFORE_A_SLOT = Pattern.compile("\\b(?:at|in|for|on|during) +(?=" + MARK + ")");

    private record Sentence(Figure figure, String text, Set<String> slots, Set<String> needed) { }

    /** A question that is an agreed sentence. Only {@link #match} makes one. */
    static final class Match {

        final Meaning meaning;
        final String sentence;

        private Match(Meaning meaning, String sentence) {
            this.meaning = meaning;
            this.sentence = sentence;
        }
    }

    private final Map<String, Sentence> sentences = new HashMap<>(); // by their fixed words

    /** @throws IllegalStateException if two owners agreed to one sentence, or one says nothing about dates */
    Wordings(List<Figure> figures) {
        for (Figure figure : figures) {
            for (String text : figure.asked()) {
                Sentence sentence = new Sentence(figure, text, slots(text),
                        slots(OPTIONAL.matcher(text).replaceAll("")));
                String words = words(SLOT.matcher(text.replaceAll("[\\[\\]]", "")).replaceAll(Found.GAP));
                if (sentences.put(words, sentence) != null || !sentence.needed().contains("when")) {
                    throw new IllegalStateException("not a sentence of its own, or without dates: " + text);
                }
            }
        }
    }

    Optional<Match> match(Parts parts, Sight sight) {
        Set<String> said = parts.slots();
        return Optional.ofNullable(sentences.get(words(parts.rest())))
                .filter(sentence -> sentence.slots().containsAll(said) && said.containsAll(sentence.needed()))
                .flatMap(sentence -> parts.meaning(sentence.figure(), sight)
                        .map(meaning -> new Match(meaning, told(sentence, said))));
    }

    /** The sentence as it was said: without the brackets, and without what the question left away. */
    private static String told(Sentence sentence, Set<String> said) {
        return OPTIONAL.matcher(sentence.text()).replaceAll(option ->
                said.containsAll(slots(option.group(1))) ? option.group(1).replace("$", "\\$") + " " : "").strip();
    }

    private static Set<String> slots(String text) {
        return SLOT.matcher(text).results().map((MatchResult slot) -> slot.group(1)).collect(Collectors.toSet());
    }

    /** Without punctuation, and without the small word before something that was found. */
    static String plain(String text) {
        return BEFORE_A_SLOT.matcher(PUNCTUATION.matcher(text).replaceAll(" ").replaceAll(" +", " ")).replaceAll("");
    }

    private static String words(String text) {
        return plain(text).replace(MARK, " ").replaceAll("\\bplease\\b", " ").strip().replaceAll(" +", " ");
    }
}
