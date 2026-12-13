package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Who is calling, resolved at the edge from the {@value #HEADER} header and {@code agent.people}. Production reads
 * a verified OIDC token instead; everything past the edge only sees the resolved {@link Requester}.
 */
@Component
public class Identity {

    public static final String HEADER = "X-User";

    private final AgentProperties.People people;

    public Identity(AgentProperties properties) {
        this.people = properties.people();
    }

    /** The caller with their role, or empty for someone the harness doesn't know. */
    public Optional<Requester> resolve(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        if (people.maintainers().contains(name)) {
            return Optional.of(new Requester(name, Role.MAINTAINER));
        }
        if (people.triagers().contains(name)) {
            return Optional.of(new Requester(name, Role.TRIAGER));
        }
        return Optional.empty();
    }

    /** True only for a maintainer the harness knows. */
    public boolean isMaintainer(String name) {
        return resolve(name).filter(r -> r.role() == Role.MAINTAINER).isPresent();
    }

    /** The suite's approver: accepted by a run's decision validator only when the run is an eval run. */
    public String suiteBot() {
        return people.suiteBot();
    }
}
