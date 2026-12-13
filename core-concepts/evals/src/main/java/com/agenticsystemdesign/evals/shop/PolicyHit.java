package com.agenticsystemdesign.evals.shop;

/** One search result: a policy document and how well it matched. */
public record PolicyHit(String docId, int version, String title, String body, double score) { }
