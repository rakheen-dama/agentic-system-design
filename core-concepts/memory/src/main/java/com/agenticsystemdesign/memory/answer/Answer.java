package com.agenticsystemdesign.memory.answer;

import com.agenticsystemdesign.memory.log.Sentence;
import java.util.List;

/**
 * What the tuner sees.
 *
 * @param known     false if we don't know: then the text says so in our words, not in the model's
 * @param sentences what the answer rests on, from the database
 * @param notes     what waits at the desk, and what wasn't read. The model never sees these
 */
public record Answer(boolean known, String text, List<Sentence> sentences, List<String> notes,
                     String runId) { }
