package com.agenticsystemdesign.memory.forget;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentence;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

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
        try {
            String shown = customer + "\n" + subject + "\n" + lines;
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(shown.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-256", e);
        }
    }

    public List<Long> ids(Fate fate) {
        return lines.stream().filter(line -> line.fate() == fate).map(line -> line.sentence().id()).toList();
    }
}
