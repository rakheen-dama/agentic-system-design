package com.agenticsystemdesign.codereviewbot.findings;

import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.util.List;

/**
 * A bug the reviewer thinks the pull request introduces.
 *
 * @param line     a line the pull request changed, in the head revision: where the comment goes
 * @param evidence the code that shows it, often in a file the pull request doesn't touch
 */
public record Finding(String path, int line, Severity severity, String explanation, List<Evidence> evidence) {

    public enum Severity { LOW, MEDIUM, HIGH }

    public record Evidence(Side side, String path, int startLine, int endLine) {

        @Override
        public String toString() {
            return path + ":" + startLine + (endLine > startLine ? "-" + endLine : "")
                    + (side == Side.BASE ? " (before this change)" : "");
        }
    }
}
