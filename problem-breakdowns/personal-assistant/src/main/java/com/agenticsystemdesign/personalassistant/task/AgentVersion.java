package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.AgentProperties.MemorySettings.Mode;

/**
 * The knobs a change to the agent turns, named, so the benchmark can run two versions on the same cases: how memory
 * reaches the model (the lesson's "if we change how the assistant remembers preferences...").
 *
 * @param memoryMode   PROFILE_AND_SEARCH (profile in every call + search) or SEARCH_ONLY (search only)
 * @param preloadNotes notes found by the task's goal, loaded before its first call (0: none)
 */
public record AgentVersion(String name, Mode memoryMode, int preloadNotes) { }
