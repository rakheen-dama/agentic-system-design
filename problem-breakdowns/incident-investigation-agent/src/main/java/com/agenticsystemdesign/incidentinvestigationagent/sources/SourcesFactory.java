package com.agenticsystemdesign.incidentinvestigationagent.sources;

import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;

/**
 * Builds the {@link Sources} for one realm, holding the worker's READ credential. Fake by default; observability
 * mode reads metrics and logs from Prometheus and Loki.
 */
public interface SourcesFactory {

    Sources forRealm(Realm realm);
}
