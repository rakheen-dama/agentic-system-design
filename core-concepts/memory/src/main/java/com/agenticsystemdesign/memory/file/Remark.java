package com.agenticsystemdesign.memory.file;

import com.agenticsystemdesign.memory.log.Sentence;

/**
 * A sentence that may change the file, waiting for a person to settle it.
 *
 * @param place  of a key or a parking space; null if nobody has said which house it is for
 * @param inFile whether the answer step may see it, beside the fact. The tidy-up's remarks never are
 */
public record Remark(long id, Subject subject, Integer place, Sentence sentence, boolean inFile) { }
