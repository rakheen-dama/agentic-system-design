package com.agenticsystemdesign.reflection.version;

import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.critic.Review;
import java.util.Set;

/**
 * One text of the run.
 *
 * @param number counts from 1, the first draft
 * @param review {@link Review#NONE} when it failed a code check, or when its review failed
 */
public record Version(int number, String text, Set<CodeFailure> failures, Review review) { }
