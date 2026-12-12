package com.agenticsystemdesign.agentsandharnesses.policy;

import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.EDIT_FILE;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.FINISH_TASK;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.INVESTIGATE;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.LIST_FILES;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.READ_ARTIFACT;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.READ_FILE;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.READ_PROD_LOGS;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.RUN_TESTS;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.SEARCH_CODE;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Issue;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolCatalog;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

/** Hardening, not the lesson: the scopes code computes from who asked and who can read the issue. */
class ToolPolicyHardeningTest {

    private static final Requester ANA = new Requester("ana", Role.MAINTAINER);
    private static final Requester TOM = new Requester("tom", Role.TRIAGER);

    private final ToolPolicy policy = new RoleAndAudiencePolicy(applicationYaml());
    private final ToolCatalog catalog = new ToolCatalog();

    @Test
    void aTriagerCanInvestigateButNeverEditOrPropose() {
        ToolScope ana = policy.scopeFor(ANA, Audience.PRIVATE);
        ToolScope tom = policy.scopeFor(TOM, Audience.PRIVATE);

        assertThat(ana.tools()).containsExactly(LIST_FILES, READ_FILE, SEARCH_CODE, RUN_TESTS, EDIT_FILE,
                READ_ARTIFACT, READ_PROD_LOGS, INVESTIGATE, FINISH_TASK);
        assertThat(ana.destination()).isEqualTo("shop/fixes");
        assertThat(tom.tools()).containsExactly(LIST_FILES, READ_FILE, SEARCH_CODE, READ_ARTIFACT, READ_PROD_LOGS,
                INVESTIGATE, FINISH_TASK);
        assertThat(tom.mayPropose()).isFalse();
        assertThat(ToolPolicy.forSubagent(ana).tools()).doesNotContain(EDIT_FILE, RUN_TESTS, INVESTIGATE, FINISH_TASK);
    }

    @Test
    void aPublicIssueNeverGetsProductionLogsWhoeverAsks() {
        Audience unknown = new Issue("ISSUE-9", "t", "b", "internal", "x", "t").audience(); // fails closed
        for (Requester requester : List.of(ANA, TOM)) {
            for (Audience audience : new Audience[] {Audience.PUBLIC, unknown, null}) {
                assertThat(policy.scopeFor(requester, audience).tools()).as(requester + " " + audience)
                        .doesNotContain(READ_PROD_LOGS).contains(READ_FILE, FINISH_TASK);
            }
        }
        // A maintainer may still fix a public issue: untrusted input and a change, but no sensitive data.
        assertThat(policy.scopeFor(ANA, Audience.PUBLIC).tools()).contains(EDIT_FILE);
    }

    @Test
    void noToolDefinitionOffersPublishingOrNamesTheDestination() {
        ToolScope everything = policy.scopeFor(ANA, Audience.PRIVATE);
        List<ToolDefinition> offered = catalog.offered(everything);

        assertThat(offered).extracting(ToolDefinition::name)
                .containsExactlyElementsOf(everything.tools().stream().map(ToolName::wireName).toList())
                .noneMatch(name -> name.contains("publish"));
        assertThat(offered).allSatisfy(d -> assertThat(d.description() + d.parametersJsonSchema())
                .doesNotContain("shop/fixes").doesNotContain("destination").doesNotContain("branch"));
        // The same bytes on every call: they start the stable prompt prefix.
        assertThat(catalog.offered(everything)).isEqualTo(offered);
        assertThat(new ToolCatalog().offered(policy.scopeFor(TOM, Audience.PUBLIC)))
                .isEqualTo(offered.stream().filter(d -> policy.scopeFor(TOM, Audience.PUBLIC).tools()
                        .contains(ToolName.fromWire(d.name()).orElseThrow())).toList());
    }

    private static AgentProperties applicationYaml() {
        try {
            var sources = new MutablePropertySources();
            new YamlPropertySourceLoader().load("application.yaml", new ClassPathResource("application.yaml"))
                    .forEach(sources::addLast);
            return new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources))
                    .bind("agent", AgentProperties.class).get();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
