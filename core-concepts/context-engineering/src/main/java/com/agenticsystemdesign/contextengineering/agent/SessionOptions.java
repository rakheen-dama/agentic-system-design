package com.agenticsystemdesign.contextengineering.agent;

/**
 * The context decisions a support session runs with. Each one is a knob in the demo, so the same customer and the
 * same question can be run both ways and compared in the ledger.
 *
 * @param strategy        PRELOAD: the store looks up orders, rules and the case note before the first call.
 *                        LAZY: the model starts with tools only and looks things up itself.
 * @param tools           NARROW: one record per tool call. WIDE: batched queries, dependencies followed inside
 *                        the tool.
 * @param definitions     CORE: the support tools. ALL: plus 24 more definitions on every call. ON_DEMAND: plus a
 *                        menu of their names and {@code find_tools} to load one. ROUTED: code matches each customer
 *                        message against the catalog and loads the matching definitions before the call.
 * @param memory          NOTE: earlier cases as a short note, transcripts behind a lookup. FULL_HISTORY: every
 *                        earlier transcript replayed into the context.
 * @param investigation   SUBAGENT: warranty questions go to a subagent with its own context. INLINE: the agent
 *                        reads the documents itself.
 * @param factUpdates     APPEND: when the store's records change (a damage report), a case update is appended to
 *                        the context. NONE: the model only has what the customer typed.
 * @param limitResults    cut big tool results and park the whole output as evidence
 * @param compaction      what to do when the context passes the threshold
 * @param compactAtTokens the threshold, or null for {@code agent.context.compact-at} of the window
 */
public record SessionOptions(Strategy strategy, ToolShape tools, Definitions definitions, MemoryMode memory,
                             Investigation investigation, FactUpdates factUpdates, Boolean limitResults,
                             CompactionStrategy compaction, Integer compactAtTokens) {

    public enum Strategy { PRELOAD, LAZY }

    public enum ToolShape { NARROW, WIDE }

    public enum Definitions { CORE, ALL, ON_DEMAND, ROUTED }

    public enum MemoryMode { NOTE, FULL_HISTORY }

    public enum Investigation { SUBAGENT, INLINE }

    public enum FactUpdates { APPEND, NONE }

    public enum CompactionStrategy { NONE, MASK, STATE_RECORD, HANDOFF, PROVIDER }

    public static final SessionOptions DEFAULTS = new SessionOptions(Strategy.PRELOAD, ToolShape.WIDE,
            Definitions.CORE, MemoryMode.NOTE, Investigation.SUBAGENT, FactUpdates.APPEND, true,
            CompactionStrategy.STATE_RECORD, null);

    /** Any option left out of a request takes the default: the setup the lesson recommends starting from. */
    public SessionOptions withDefaults() {
        SessionOptions d = DEFAULTS;
        return new SessionOptions(strategy != null ? strategy : d.strategy, tools != null ? tools : d.tools,
                definitions != null ? definitions : d.definitions, memory != null ? memory : d.memory,
                investigation != null ? investigation : d.investigation,
                factUpdates != null ? factUpdates : d.factUpdates,
                limitResults != null ? limitResults : d.limitResults,
                compaction != null ? compaction : d.compaction, compactAtTokens);
    }
}
