package com.agenticsystemdesign.personalassistant.conversation;

/**
 * Port (WP-B): the front door's way in. Saves the user's message in their conversation and hands it to their
 * conversation workflow (Update-with-start on {@code conv-<user>}); returns once the message is saved, before any
 * reply (the lesson's {@code POST /messages -> 202}). The benchmark posts its cases' messages the same way.
 */
public interface Conversations {

    /** @return the saved message's seq in the user's event log */
    long post(String userId, String text);
}
