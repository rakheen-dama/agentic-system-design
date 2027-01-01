package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.plan.Calls;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/** Asks the agents of all open parts at once, about the same reading of the sheet. */
public final class SideBySide {

    private SideBySide() { }

    /** In the order in which they come back. */
    public static Map<Part, Answer> ask(Agent agent, Snapshot read) {
        var answers = Collections.synchronizedMap(new LinkedHashMap<Part, Answer>());
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) { // closing it waits for all of them
            for (Part part : read.open()) {
                threads.submit(() -> answers.put(part, Calls.ask(() -> agent.answer(part, read, 0), Answer::none)));
            }
        }
        return answers;
    }
}
