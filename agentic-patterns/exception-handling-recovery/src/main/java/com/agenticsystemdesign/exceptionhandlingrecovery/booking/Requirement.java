package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

import java.util.Arrays;
import java.util.List;

/**
 * Everything a request can need, as far as we can look for it. The prompt describes each one by who needs it, since
 * that is how requests are written: "one of us uses a wheelchair", not "no stairs".
 */
public enum Requirement {
    STEP_FREE(Need.HALL, "step-free access", "for people who use a wheelchair or can't manage stairs"),
    HEARING_LOOP(Need.HALL, "a hearing loop", "for people with hearing aids"),
    WHEELCHAIR_LIFT(Need.COACH, "a wheelchair lift", "for people who use a wheelchair"),
    TOILET(Need.COACH, "a toilet on the coach", "for people who need a toilet on the way"),
    CHILD_SEATS(Need.COACH, "child seats", "for small children"),
    GLUTEN_FREE(Need.LUNCH, "gluten-free food", "for people who can't have gluten"),
    VEGAN(Need.LUNCH, "vegan food", "for people who eat nothing from animals"),
    NUT_FREE(Need.LUNCH, "nut-free food", "for people with a nut allergy"),
    HALAL(Need.LUNCH, "halal food", "for people who eat halal");

    private final Need need;
    private final String label;
    private final String forWhom;

    Requirement(Need need, String label, String forWhom) {
        this.need = need;
        this.label = label;
        this.forWhom = forWhom;
    }

    public static List<Requirement> of(Need need) {
        return Arrays.stream(values()).filter(requirement -> requirement.need == need).toList();
    }

    /** As the report names it. */
    public String label() {
        return label;
    }

    /** As the model reads it. These words were probed: a changed one needs a new probe. */
    public String forWhom() {
        return forWhom;
    }
}
