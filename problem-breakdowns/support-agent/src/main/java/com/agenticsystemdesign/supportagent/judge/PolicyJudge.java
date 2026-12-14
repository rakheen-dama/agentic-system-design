package com.agenticsystemdesign.supportagent.judge;

/**
 * Port (WP4): a separate model call, on a clean context, that decides whether the packet's evidence meets its
 * condition. Stores the packet, its hash and the verdict in {@code judge_reviews}.
 */
public interface PolicyJudge {

    JudgeVerdict judge(String actionId, ReviewPacket packet, String budgetKey, String caseId);
}
