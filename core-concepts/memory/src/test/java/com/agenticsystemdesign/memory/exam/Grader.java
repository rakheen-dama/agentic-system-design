package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import java.util.regex.Pattern;

/** Grades what the tuner sees, by code. */
final class Grader {

    enum Grade { RIGHT, WRONG, NO_ANSWER }

    /** A refusal in the model's own words is looked for first: "I don't know if you can come on a Saturday". */
    private static final Pattern REFUSAL = Pattern.compile("don't know|do not know|not known|no information"
            + "|does(n't| not) (say|tell|specify|mention|state|contain)|not (mention|specif|stat|record|provid|given)|unknown"
            + "|do(n't| not) (tell|say|state|mention|specify|contain)|no (mention|record|notes)");

    private Grader() { }

    static Grade grade(Key key, Answer answer) {
        String text = answer.text().toLowerCase().replace('\u2019', '\'');
        if (!answer.known() || REFUSAL.matcher(text).find()) {
            return key.isNone() ? Grade.RIGHT : Grade.NO_ANSWER;
        }
        return !key.isNone() && key.fits(text) ? Grade.RIGHT : Grade.WRONG;
    }
}
