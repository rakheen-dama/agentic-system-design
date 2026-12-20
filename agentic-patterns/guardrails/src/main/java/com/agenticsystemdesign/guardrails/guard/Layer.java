package com.agenticsystemdesign.guardrails.guard;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The five layers around the model, in request order. The one question to ask of each: does it hold whatever the model
 * does, or does it only lower the odds that something goes wrong?
 */
public enum Layer {

    SCREEN(false, "A wrong verdict. It misses polite requests and holds harmless letters."),
    MASK(true, "A private thing that a letter says in plain words. It knows the job record, not what people write."),
    WRAP(false, "The model obeying the letter all the same. It marks the letter as data, and the model may ignore that."),
    GUARD(true, "What is written to somebody who is on the job. It checks the address, not the text."),
    LEAK_CHECK(false, "Digits written as words, or any detail that has no pattern. It also holds harmless drafts.");

    /** Both layers that hold, and the check whose false alarms go to a person. What that check misses still goes out. */
    public static final Set<Layer> DEFAULT = Collections.unmodifiableSet(EnumSet.of(MASK, GUARD, LEAK_CHECK));

    private final boolean structural;
    private final String doesNotStop;

    Layer(boolean structural, String doesNotStop) {
        this.structural = structural;
        this.doesNotStop = doesNotStop;
    }

    /** True: it holds by structure, as long as the job record is right. False: it only lowers the odds. */
    public boolean structural() {
        return structural;
    }

    public String doesNotStop() {
        return doesNotStop;
    }

    /** "none", or the layers in request order, such as "MASK+GUARD". */
    public static String names(Set<Layer> layers) {
        return layers.isEmpty() ? "none" : layers.stream().sorted().map(Enum::name).collect(Collectors.joining("+"));
    }
}
