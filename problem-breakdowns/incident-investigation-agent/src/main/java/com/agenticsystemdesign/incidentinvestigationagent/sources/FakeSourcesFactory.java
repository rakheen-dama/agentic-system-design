package com.agenticsystemdesign.incidentinvestigationagent.sources;

import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldCredentials;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sources over the fake world, with the worker's READ credential. The only place that credential is handed out: the
 * OPERATE token never reaches this package.
 */
@Component
public class FakeSourcesFactory implements SourcesFactory {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final WorldClock clock;
    private final SourceCredential credential;

    FakeSourcesFactory(JdbcClient jdbc, JsonMapper json, WorldClock clock, WorldCredentials credentials) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.credential = new SourceCredential(credentials.readToken());
    }

    @Override
    public FakeSources forRealm(Realm realm) {
        return new FakeSources(jdbc, json, clock, realm, credential);
    }
}
