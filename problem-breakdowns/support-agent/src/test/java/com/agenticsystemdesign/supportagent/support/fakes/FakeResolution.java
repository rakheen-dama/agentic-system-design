package com.agenticsystemdesign.supportagent.support.fakes;

import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.CheckRequest;
import com.agenticsystemdesign.supportagent.resolution.PastCase;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import java.util.List;

/** Test-only stand-in until WP-C/WP-A are integrated: no actions on any case. */
public class FakeResolution implements Resolution {

    @Override
    public ActionView checkRefund(CheckRequest request) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView requestIssue(String caseId, String customerId, String checkId) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView confirm(String caseId, String customerId, String actionId, String bindingHash) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView decline(String caseId, String customerId, String actionId) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView repDecide(String caseId, String repId, String actionId, boolean approve, String note) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView submit(String actionId) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView refresh(String actionId) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public ActionView view(String actionId) {
        throw new UnsupportedOperationException("WP-A");
    }

    @Override
    public List<ActionView> forCase(String caseId) {
        return List.of();
    }

    @Override
    public List<PastCase> pastCases(String customerId, String excludingCaseId, int limit) {
        return List.of();
    }
}
