package com.agenticsystemdesign.memory.read;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentence;
import java.time.LocalDate;

/**
 * What the model found in one sentence about one subject.
 *
 * @param leftover the copy step didn't pick this sentence; the second question did
 * @param shown    the sentence of the file that it was compared with; null if there was none
 * @param verdict  null if the reply couldn't be read
 */
public record Finding(Subject subject, Sentence sentence, boolean leftover, Sentence shown, Verdict verdict) {

    /** The first day on which it holds: the date in the sentence, or else the day on which it was written. */
    public LocalDate begins() {
        return isDated() ? DatesInText.in(sentence.text(), sentence.on()).getFirst().date() : sentence.on();
    }

    /** Is this address another house, or the first we hear of the one where the piano has been all along? */
    public boolean isAMove(CustomerFile file) {
        return isDated() || file.facts().stream()
                .anyMatch(fact -> fact.subject() == Subject.ADDRESS && fact.place() == file.place());
    }

    private boolean isDated() {
        return verdict.time() == Verdict.Time.FROM_DATE;
    }
}
