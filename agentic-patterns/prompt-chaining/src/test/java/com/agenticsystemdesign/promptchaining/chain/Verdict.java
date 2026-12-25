package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.FactSheet;

/** How the live test grades one object, against a key that a person wrote. */
enum Verdict {

    RIGHT, RIGHTLY_STOPPED, WRONGLY_STOPPED, WRONG_BUT_PASSED;

    /** @param maker null if the notes don't lead to anybody in the makers file: then the only right thing is to stop */
    record Key(String maker, Integer year) { }

    /** @param passed the facts that got through the gate; null if the chain stopped */
    static Verdict ofChain(Key key, FactSheet passed) {
        if (passed == null) {
            return key.maker() == null ? RIGHTLY_STOPPED : WRONGLY_STOPPED;
        }
        return passed.equals(new FactSheet(key.maker(), key.year())) ? RIGHT : WRONG_BUT_PASSED;
    }

    /** The one prompt can't stop. Where nobody fits, saying so is right, whatever the texts then say. */
    static boolean onePromptIsRight(Key key, FactSheet answer) {
        return key.maker() == null ? FactSheet.NOT_LISTED.equals(answer.maker())
                : answer.equals(new FactSheet(key.maker(), key.year()));
    }
}
