package com.agenticsystemdesign.memory.read;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.Verdict.About;
import com.agenticsystemdesign.memory.read.Verdict.File;
import com.agenticsystemdesign.memory.read.Verdict.Time;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * What a sentence does to the file. The model has described it; these rules decide, and the first that fits counts.
 * In doubt the sentence stands beside the fact as a remark, and a person settles it.
 */
public enum Effect {

    NOTHING,
    /** It ends what the file said before. */
    NEW_FACT,
    /** In the file, beside the fact, not settled. */
    REMARK,
    /** At the desk only: the answer step never sees it. */
    DESK_REMARK;

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}@.'_-]*[\\p{L}\\p{N}_]");

    /**
     * @param file what is on file on the day of the message
     * @param late a message written after this one has been read already
     */
    public static Effect of(Finding found, CustomerFile file, boolean late) {
        Effect effect = ofTheSentence(found, file, late);
        // Is the key for the old house or for the new one? Only a person can say.
        boolean whichPlace = found.subject().goesWithTheHouse()
                && file.announced(Subject.ADDRESS).isPresent();
        return whichPlace && effect != NOTHING ? DESK_REMARK : effect;
    }

    private static Effect ofTheSentence(Finding found, CustomerFile file, boolean late) {
        Verdict says = found.verdict();
        if (says == null) {
            return REMARK;
        }
        if (found.leftover() && says.file() != File.DIFFERENT) {
            return NOTHING;
        }
        if (says.about() == About.OTHER || says.time() == Time.LONG_AGO || says.time() == Time.OPEN) {
            return found.leftover() ? DESK_REMARK : NOTHING;
        }
        Sentence known = file.known(found.subject()).map(fact -> fact.sentence()).orElse(null);
        if (late || file.announced(found.subject()).isPresent() || !Objects.equals(known, found.shown())) {
            return REMARK; // also when the file has changed since the model saw it
        }
        if (known == null) {
            return NEW_FACT;
        }
        if (says.file() == File.SAME) {
            return tellsMoreThan(known.text(), found.sentence().text()) ? REMARK : NOTHING;
        }
        return says.time() == Time.SHORT_TIME || says.file() == File.EXTRA ? REMARK : NEW_FACT;
    }

    /** "The same", with another house number in it? Then somebody should look. */
    static boolean tellsMoreThan(String known, String sentence) {
        Set<String> old = new HashSet<>();
        words(known).forEach(word -> old.add(word.toLowerCase(Locale.ROOT)));
        List<String> words = words(sentence);
        for (int i = 0; i < words.size(); i++) {
            if ((hasDigit(words.get(i)) || i > 0 && isName(words.get(i)))
                    && !old.contains(words.get(i).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> words(String text) {
        return WORD.matcher(text).results().map(MatchResult::group).toList();
    }

    private static boolean hasDigit(String word) {
        return word.codePoints().anyMatch(Character::isDigit);
    }

    private static boolean isName(String word) {
        return word.length() > 1 && Character.isUpperCase(word.codePointAt(0)) && !word.startsWith("I'");
    }
}
