package com.agenticsystemdesign.parallelization.vote;

/**
 * A yes/no question about a contract clause.
 *
 * @param expected the right answer, YES or NO. Only the demo and the live test look at it, never the vote
 */
public record Question(String clauseText, String question, String expected) { }
