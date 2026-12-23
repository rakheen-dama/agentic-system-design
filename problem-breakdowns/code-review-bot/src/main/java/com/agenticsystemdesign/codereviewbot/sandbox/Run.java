package com.agenticsystemdesign.codereviewbot.sandbox;

/** How the check ended on one revision, and what it printed. */
public record Run(Ended ended, String output) {

    static final int PASSED = 0;
    static final int FAILED = 41;
    static final int DID_NOT_COMPILE = 42;

    public enum Ended {
        PASSED, FAILED, DID_NOT_COMPILE, TIMED_OUT,
        /** It ended in a way the check can't end by itself (out of memory, killed). */
        CRASHED,
        /** Nothing ran: no Docker, no image, no worker. */
        NOT_RUN;

        static Ended of(int exitCode) {
            return switch (exitCode) {
                case Run.PASSED -> PASSED;
                case Run.FAILED -> FAILED;
                case Run.DID_NOT_COMPILE -> DID_NOT_COMPILE;
                case 125 -> NOT_RUN;                    // docker's own failure
                default -> CRASHED;
            };
        }
    }
}
