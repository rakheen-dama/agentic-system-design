package com.agenticsystemdesign.personalassistant.broker;

import java.util.Map;

/**
 * What the agent asks for. It names the action; it can't approve it, and the broker decides whether it needs
 * approval ({@code ApprovalPolicy}), never the agent.
 *
 * @param params the action's parameters as strings (recipient, subject, body / title, start, end, attendees)
 */
public record ActionProposal(String taskId, String callId, ActionKind kind, Map<String, String> params) {

    public ActionProposal {
        params = Map.copyOf(params);
    }
}
