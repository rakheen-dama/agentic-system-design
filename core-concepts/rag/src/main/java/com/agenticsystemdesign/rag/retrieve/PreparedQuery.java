package com.agenticsystemdesign.rag.retrieve;

/**
 * The question as the user asked it, and the text search will actually use.
 *
 * @param question   what the user asked; the answer must address this
 * @param searchText the standalone rewrite of a follow-up, or the question itself
 * @param vector     {@code searchText} embedded as a query (null when vector search is off)
 */
public record PreparedQuery(String question, String searchText, boolean rewritten, float[] vector) { }
