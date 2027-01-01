package com.agenticsystemdesign.multiagentcoordination.rival;

import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;

/** A model that only reads the letter. */
public interface Reader {

    Needs read(Letter letter) throws Exception;
}
