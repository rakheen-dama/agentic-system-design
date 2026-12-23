package com.agenticsystemdesign.codereviewbot.snapshot;

/** What one review may see: this repository, at these two commits. Set at intake, never by a model. */
public record ReviewScope(String reviewId, String repo, String baseSha, String headSha) { }
