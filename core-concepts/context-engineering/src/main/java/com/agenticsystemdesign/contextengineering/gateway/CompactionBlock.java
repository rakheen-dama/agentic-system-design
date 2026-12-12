package com.agenticsystemdesign.contextengineering.gateway;

/**
 * A summary the provider wrote in place of earlier messages (Claude's on-demand compaction). It must go back
 * exactly as it came, signature included: we can read it, but we can't edit it.
 */
public record CompactionBlock(String content, String signature) { }
