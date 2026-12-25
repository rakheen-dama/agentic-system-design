package com.agenticsystemdesign.promptchaining.exhibit;

import java.text.Normalizer;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * The museum's own list of makers. The facts gate judges with it because neither the model nor the notes wrote it. It
 * knows people, not objects: who worked when, and not who made what.
 */
@Component
public class MakersFile {

    private final List<Maker> makers;

    public MakersFile() {
        this(MuseumFile.read().makers());
    }

    public MakersFile(List<Maker> makers) {
        this.makers = List.copyOf(makers);
    }

    /**
     * The makers whose surname is in the notes, in the file's order. Notes shout sometimes: "HARKER" is Harker. And an
     * accent can be stored in two ways.
     */
    public List<Maker> mentionedIn(List<String> notes) {
        String text = joinAccents(String.join("\n", notes));
        return makers.stream().filter(maker -> wholeWord(maker.surname()).matcher(text).find()).toList();
    }

    private static String joinAccents(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    private static Pattern wholeWord(String word) {
        return Pattern.compile("(?<!\\w)" + Pattern.quote(joinAccents(word)) + "(?!\\w)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    }
}
