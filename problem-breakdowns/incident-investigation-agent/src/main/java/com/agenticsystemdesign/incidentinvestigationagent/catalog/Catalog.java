package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.util.List;
import java.util.Optional;

/**
 * The service catalog and its dependency graph. Guarantee: tools take catalog ids only (an enum in their schema),
 * and every source-system name comes from here. The graph can be incomplete (an edge nobody registered), so it is a
 * starting point for the investigation, not the truth.
 */
public interface Catalog {

    Optional<ServiceInfo> service(String serviceId);

    /** What {@code serviceId} depends on (one hop). */
    List<Relationship> dependencies(String serviceId);

    /** What depends on {@code serviceId} (one hop). */
    List<Relationship> dependents(String serviceId);

    List<String> allIds();
}
