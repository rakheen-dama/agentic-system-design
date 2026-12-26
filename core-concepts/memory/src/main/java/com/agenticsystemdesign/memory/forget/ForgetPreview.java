package com.agenticsystemdesign.memory.forget;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentence;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** What a person sees before a subject is forgotten: every sentence of the customer, in one of three lists. */
public record ForgetPreview(String customer, Subject subject, List<Line> lines) {

    public enum Fate {
        /** The subject points at it, or once did. */
        GOES,
        /** No other subject has a fact in it, so nothing says that we need it. */
        GOES_UNLESS_YOU_LET_IT_STAY,
        /** Another subject's fact. "These stay. Read them": it may tell this subject all the same. */
        STAYS_UNLESS_YOU_REMOVE_IT
    }

    /** @param takesWithIt the other subjects that lose a fact or an open remark if this sentence goes */
    public record Line(Fate fate, Sentence sentence, String takesWithIt) { }

    /** Names exactly what was shown. A click that sends it confirms that and nothing else. */
    public String hash() {
        return UUID.nameUUIDFromBytes(toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    public List<Long> ids(Fate fate) {
        return lines.stream().filter(line -> line.fate() == fate).map(line -> line.sentence().id()).toList();
    }
}
