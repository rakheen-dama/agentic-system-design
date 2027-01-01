package com.agenticsystemdesign.multiagentcoordination.team;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;

/** One part, one reading of the sheet, and the money that isn't offered because others need it. */
public interface Agent {

    Answer answer(Part part, Snapshot read, int kept) throws Exception;
}
