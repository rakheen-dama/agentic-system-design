package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.chain.Verdict.Key;
import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * {@code held-out.yaml}: objects from an agent that has seen neither the prompts nor the plan. The set may be used
 * once, so its keys are checked before a model sees any of it.
 */
record HeldOut(List<Maker> makers, List<Item> objects) {

    /**
     * @param kind  what makes the notes easy or hard; NOBODY: nobody from the file made it
     * @param maker a full name from the makers, or NOT_LISTED; then {@code year} is null
     */
    record Item(String id, String kind, String title, String description, List<String> notes, String maker,
                Integer year) {

        Exhibit exhibit() {
            return new Exhibit(id, title, description, notes);
        }

        Key key() {
            return FactSheet.NOT_LISTED.equals(maker) ? new Key(null, null) : new Key(maker, year);
        }
    }

    /** Empty until somebody has written the file. */
    static Optional<HeldOut> read() throws IOException {
        try (InputStream in = HeldOut.class.getResourceAsStream("/held-out.yaml")) {
            return in == null ? Optional.empty()
                    : Optional.of(YAMLMapper.builder().build().readValue(in, HeldOut.class));
        }
    }

    MakersFile makersFile() {
        return new MakersFile(makers);
    }

    /** What is wrong with the keys. A right answer that the model can't give, or the gate refuses, is our mistake. */
    List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Item item : objects) {
            if (!ids.add(item.id())) {
                mistakes.add(item.id() + ": this id is used twice");
            }
            if ("NOBODY".equals(item.kind()) != (item.key().maker() == null)) {
                mistakes.add(item.id() + ": NOBODY and NOT_LISTED go together");
            }
            if (item.key().maker() == null) {
                if (item.year() != null) {
                    mistakes.add(item.id() + ": NOT_LISTED, and yet a year");
                }
            } else if (item.year() == null) {
                mistakes.add(item.id() + ": no year");
            } else {
                CheckedFacts.check(item.exhibit(), makersFile(), Harness.facts(item.maker(), item.year())).reasons()
                        .forEach(reason -> mistakes.add(item.id() + ": the gate refuses the right answer: " + reason));
            }
        }
        return mistakes;
    }
}
