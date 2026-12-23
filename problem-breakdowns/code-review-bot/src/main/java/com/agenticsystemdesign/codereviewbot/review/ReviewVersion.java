package com.agenticsystemdesign.codereviewbot.review;

/**
 * What a review ran on, frozen when it was requested: a model profile and, after a plus, what was switched off. So two
 * versions can be compared on one pull request, and an old review still says what made it.
 */
public final class ReviewVersion {

    /** The model has text search only, without the code graph's two tools. */
    public static final String NO_GRAPH = "no-graph";

    private ReviewVersion() { }

    public static String profile(String version) {
        return version.split("\\+", 2)[0];
    }

    static boolean without(String version, String flag) {
        return version.endsWith("+" + flag);
    }
}
