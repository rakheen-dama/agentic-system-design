package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.gate.Ran;
import java.util.UUID;

/** Results as they came back. They take a {@link Ran} only, so nobody can file rows under a query they didn't come from. */
public interface Results {

    /** An official query brings its figure and version; a one-off has neither, and that is what its label shows. */
    SavedResult save(UUID question, Ran ran);
}
