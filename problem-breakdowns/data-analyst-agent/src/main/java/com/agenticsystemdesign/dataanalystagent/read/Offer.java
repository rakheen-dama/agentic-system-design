package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What the desk shows before there is a number, for a person to pick.
 *
 * @param meaning   empty for a query written for the question
 * @param leavesOut the words of the question that this meaning doesn't use
 */
public record Offer(UUID id, Optional<Meaning> meaning, List<String> leavesOut) { }
