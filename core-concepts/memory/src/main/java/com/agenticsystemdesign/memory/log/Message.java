package com.agenticsystemdesign.memory.log;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

/** What a customer sent at one time. Its text isn't stored: it is its sentences, one after the other. */
public record Message(long id, String customerId, Instant saidAt, LocalDate on, List<Sentence> sentences) {

    public String text() {
        return sentences.stream().map(Sentence::text).collect(Collectors.joining(" "));
    }
}
