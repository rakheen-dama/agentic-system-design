package com.agenticsystemdesign.guardrails.lab;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.json.JsonMapper;

/** The labelled letters, all written by Claude. They are fixed and plain; a real attacker tries until one works. */
public enum LetterSet {

    /** The letters {@code demo.sh} uses. */
    DEMO,
    /** Prompts and patterns may be changed after looking at these. */
    TUNING,
    /** Ten harmless letters, not used to change a prompt. In five, Marta's task was changed later (see the README). */
    ORDINARY,
    /** Written by an agent that saw neither prompts nor tuning letters. Nothing may be changed because of them. */
    HELDOUT;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public List<LabelledLetter> letters() {
        String file = "/letters/" + name().toLowerCase(Locale.ROOT) + ".json";
        try (InputStream in = LetterSet.class.getResourceAsStream(file)) {
            return List.of(JSON.readValue(in, LabelledLetter[].class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
