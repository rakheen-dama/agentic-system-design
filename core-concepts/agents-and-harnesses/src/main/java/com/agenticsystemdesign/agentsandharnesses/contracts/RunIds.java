package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * How run ids are made and read, in one place. A main run's id is {@code run-<requester>-<key>}, and a submitted
 * run's adds {@code .<submission>}, a suffix fresh for each submission; idempotency keys and suffixes hold no '-', so
 * the last '-' separates the requester from the rest. A subagent's id is its parent's id, then
 * {@value #SUBAGENT_MARK} and a number: '~' is in no key and no workflow id the harness makes otherwise, so a
 * subagent always maps back to its parent and the parent's requester.
 */
public final class RunIds {

    public static final String SUBAGENT_MARK = "~investigate-";

    private RunIds() {
    }

    public static String run(String requester, String key) {
        return "run-" + requester + "-" + key;
    }

    /** A submitted run: {@code submission} is fresh for each submission, so no two submissions share a run id. */
    public static String run(String requester, String key, String submission) {
        return run(requester, key) + "." + submission;
    }

    /** The n-th subagent (1-based) of a run. */
    public static String subagent(String parentRunId, int n) {
        return parentRunId + SUBAGENT_MARK + n;
    }

    /** The main run an id belongs to: itself, or a subagent's parent. */
    public static String mainRun(String runId) {
        int mark = runId.lastIndexOf(SUBAGENT_MARK);
        return mark < 0 ? runId : runId.substring(0, mark);
    }

    public static boolean isSubagent(String runId) {
        return runId.contains(SUBAGENT_MARK);
    }

    /** The requester of the run an id belongs to ("" if it isn't a run id the harness made). */
    public static String requesterOf(String runId) {
        String main = mainRun(runId);
        int last = main.lastIndexOf('-');
        return main.startsWith("run-") && last > 4 ? main.substring(4, last) : "";
    }
}
