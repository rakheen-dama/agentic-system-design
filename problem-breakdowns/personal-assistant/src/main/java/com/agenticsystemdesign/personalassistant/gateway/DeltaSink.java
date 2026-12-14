package com.agenticsystemdesign.personalassistant.gateway;

/**
 * Where a streaming call sends the reply text as it is generated (reasoning never goes here: it is not for the
 * user). The user's live stream forwards it over SSE; nothing here is saved, the finished message is.
 */
public interface DeltaSink {

    /** The next piece of visible reply text. */
    void text(String delta);

    /** The text sent so far is void: the gateway is about to try the call again. */
    void reset();

    DeltaSink NONE = new DeltaSink() {
        @Override
        public void text(String delta) {
        }

        @Override
        public void reset() {
        }
    };
}
