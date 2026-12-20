package com.agenticsystemdesign.routing.report;

/**
 * A labelled message.
 *
 * @param expected the one route it is for; or, when no single route is right, {@link #SEVERAL_FIT} or
 *                 {@link #NONE_FITS}, and then the member should be asked
 */
public record RoutingCase(String message, String expected) {

    public static final String SEVERAL_FIT = "SEVERAL_FIT";
    public static final String NONE_FITS = "NONE_FITS";

    boolean shouldAsk() {
        return expected.equals(SEVERAL_FIT) || expected.equals(NONE_FITS);
    }
}
