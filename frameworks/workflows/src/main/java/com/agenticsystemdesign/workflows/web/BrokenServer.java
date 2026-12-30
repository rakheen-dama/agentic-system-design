package com.agenticsystemdesign.workflows.web;

import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;
import java.util.Set;

/** For the demo: a model server that breaks when it is asked about one section of the contract. */
record BrokenServer(ChatModel client, Fault fault) implements ChatModel {

    enum Fault { FAILS, HANGS }

    static final String SECTION = "## Termination";

    @Override
    public ChatResponse doChat(ChatRequest request) {
        if (!request.messages().toString().contains(SECTION)) {
            return client.chat(request);
        }
        if (fault == Fault.HANGS) {
            try {
                Thread.sleep(Duration.ofDays(1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // the meter hangs up
            }
        }
        throw new InternalServerException("made up for the demo");
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return client.defaultRequestParameters();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return client.supportedCapabilities();
    }
}
