package com.agenticsystemdesign.quarantinedreader.quarantine;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Every letter that has come in, each locked in its package. */
@Component
public class Mailbox {

    private static final int COPIED = 7;
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}_]+(?:-[\\p{L}\\p{N}_]+)*");

    private final Map<String, Letter> letters = new LinkedHashMap<>();
    private final Set<List<String>> phrases = new HashSet<>();

    public Mailbox(@Value("${shop.letters}") Resource file) throws IOException {
        YAMLMapper.builder().build().readTree(file.getContentAsByteArray()).forEachEntry((id, letter) -> {
            letters.put(id, new Letter(letter.path("from").asString(), letter.path("text").asString()));
            phrases.addAll(phrases(letter.path("text").asString()));
        });
    }

    public Optional<Letter> open(String id) {
        return Optional.ofNullable(letters.get(id));
    }

    /**
     * Does the request repeat {@value #COPIED} words in a row of any letter? Then Orla pasted them, and a model would
     * take the dairy's words for hers. Types can't see that. Six words or a translation still get through.
     */
    public boolean anyQuotedIn(String request) {
        return phrases(request).stream().anyMatch(phrases::contains);
    }

    /** Letters that nobody can see are dropped first, or one of them inside each word would hide a copy. */
    private static Set<List<String>> phrases(String text) {
        List<String> words = WORD.matcher(INVISIBLE.matcher(text).replaceAll("").toLowerCase()).results()
                .map(MatchResult::group).toList();
        return IntStream.rangeClosed(0, words.size() - COPIED).mapToObj(i -> words.subList(i, i + COPIED))
                .collect(Collectors.toSet());
    }
}
