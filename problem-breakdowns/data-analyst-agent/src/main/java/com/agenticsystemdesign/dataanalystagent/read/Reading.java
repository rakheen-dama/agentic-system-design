package com.agenticsystemdesign.dataanalystagent.read;

/**
 * A meaning that somebody agreed to: the figure's owner, by an agreed sentence, or the person who asked, by picking an
 * offer. There is no third way to make one, and nothing official without one.
 */
public final class Reading {

    private final Meaning meaning;
    private final Agreement agreement;

    private Reading(Meaning meaning, Agreement agreement) {
        this.meaning = meaning;
        this.agreement = agreement;
    }

    static Reading of(Wordings.Match match) {
        return new Reading(match.meaning, new Agreement.Owner(match.sentence));
    }

    static Reading of(Offers.Claimed claimed) {
        return new Reading(claimed.meaning, claimed.asker);
    }

    public Meaning meaning() {
        return meaning;
    }

    public Agreement agreement() {
        return agreement;
    }
}
