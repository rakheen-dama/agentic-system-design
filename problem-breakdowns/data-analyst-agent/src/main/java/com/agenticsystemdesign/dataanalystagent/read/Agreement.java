package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;
import java.util.UUID;

/** Who says that a question asks for this figure. */
public sealed interface Agreement {

    /** The figure's owner, in advance. @param sentence with a name for each thing that was filled in */
    record Owner(String sentence) implements Agreement { }

    /** Whoever asked, after they had seen the meaning and what it leaves out. */
    record Asker(UUID offer, String person, String question, List<String> leavesOut) implements Agreement { }
}
