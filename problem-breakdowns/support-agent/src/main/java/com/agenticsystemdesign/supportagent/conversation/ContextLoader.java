package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.commerce.CommerceClient;
import com.agenticsystemdesign.supportagent.conversation.ContextAssembler.StateRecord;
import com.agenticsystemdesign.supportagent.policy.PolicyCatalog;
import com.agenticsystemdesign.supportagent.policy.PolicyVersion;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Plumbing: reads what one agent call is built from. The history and the state record from the event log; the
 * customer's recent orders from commerce; their past cases and this case's live action status from the Resolution
 * Service; the policy titles from the policy store.
 */
@Component
class ContextLoader {

    /** The latest state record (or null) and the events after it, without compaction markers. */
    record History(StateRecord record, List<CaseEvent> events) { }

    private final CaseEventLog log;
    private final CommerceClient commerce;
    private final Resolution resolution;
    private final PolicyCatalog policies;
    private final AgentProperties.ContextSettings settings;
    private final Clock clock;

    ContextLoader(CaseEventLog log, CommerceClient commerce, Resolution resolution, PolicyCatalog policies,
                  AgentProperties properties, Clock clock) {
        this.log = log;
        this.commerce = commerce;
        this.resolution = resolution;
        this.policies = policies;
        this.settings = properties.context();
        this.clock = clock;
    }

    History history(String caseId) {
        // Only the live part of the log: everything after the last fold's cut (not after the marker itself, which is
        // appended later than the events it leaves verbatim). The case workflow is the only writer and compacts
        // before it steps, so the marker and the tail are read from the same history.
        CaseEvent last = log.latest(caseId, EventType.CONTEXT_COMPACTED).orElse(null);
        long through = last == null ? 0 : last.payload().path("through_seq").asLong();
        StateRecord record = last == null ? null : new StateRecord(through, last.payload().path("record"));
        List<CaseEvent> events = log.after(caseId, through, true).stream()
                .filter(e -> e.type() != EventType.CONTEXT_COMPACTED).toList();
        return new History(record, events);
    }

    ContextAssembler.Inputs inputs(String caseId, String customerId, List<String> harnessNotes) {
        History history = history(caseId);
        return new ContextAssembler.Inputs(policyTitles(),
                commerce.recentOrders(customerId, settings.recentOrders()),
                resolution.pastCases(customerId, caseId, settings.pastCases()),
                history.record(), history.events(), resolution.forCase(caseId), harnessNotes,
                LocalDate.now(clock.withZone(ZoneOffset.UTC)));
    }

    /** The newest version's title of each policy, by policy id: a stable list for the cached prefix. */
    private List<String> policyTitles() {
        return policies.all().stream()
                .collect(Collectors.toMap(PolicyVersion::policyId, p -> p,
                        (a, b) -> a.version() >= b.version() ? a : b, TreeMap::new))
                .values().stream().sorted(Comparator.comparing(PolicyVersion::policyId))
                .map(p -> p.title() + " (" + p.policyId() + ")").toList();
    }
}
