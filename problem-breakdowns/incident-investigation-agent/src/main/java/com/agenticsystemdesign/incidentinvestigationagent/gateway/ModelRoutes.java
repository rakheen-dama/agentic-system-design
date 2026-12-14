package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.RoleModel;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Which adapter answers each {@link Role}, from the active profile ({@code agent.model.profile}). Built once at
 * startup and refused there if incomplete: every role must be mapped, and a profile that sends a role to Anthropic
 * needs a credential. Nothing falls back silently to another provider.
 */
public final class ModelRoutes {

    /** One role's adapter and how the profile says to run it. */
    public record Route(Role role, ModelAdapter adapter, boolean think, String effort) { }

    private final String profile;
    private final Map<Role, Route> routes;

    private ModelRoutes(String profile, Map<Role, Route> routes) {
        this.profile = profile;
        this.routes = routes;
    }

    /**
     * @param table          the profile's roles ({@code agent.model.profiles.<profile>})
     * @param adapterFor     makes (or reuses) the adapter for a provider and model
     * @param hasAnthropicKey whether an Anthropic credential is available
     */
    public static ModelRoutes build(String profile, Map<String, RoleModel> table,
                                    Function<RoleModel, ModelAdapter> adapterFor, boolean hasAnthropicKey) {
        if (table == null) {
            throw new IllegalStateException("No model profile '" + profile + "' under agent.model.profiles");
        }
        List<String> onAnthropic = java.util.Arrays.stream(Role.values())
                .filter(r -> table.get(r.key()) != null && "anthropic".equals(table.get(r.key()).provider()))
                .map(Role::name).toList();
        if (!onAnthropic.isEmpty() && !hasAnthropicKey) {
            throw new IllegalStateException(("Model profile '%s' sends %s to Anthropic, but no Anthropic credential "
                    + "is set (ANTHROPIC_API_KEY, ANTHROPIC_AUTH_TOKEN or `ant auth login`). Set one, or run every "
                    + "role locally with AGENT_MODEL_PROFILE=all-local.").formatted(profile, onAnthropic));
        }
        Map<Role, Route> routes = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            RoleModel m = table.get(role.key());
            if (m == null) {
                throw new IllegalStateException("Model profile '" + profile + "' has no entry for role "
                        + role.key());
            }
            routes.put(role, new Route(role, adapterFor.apply(m), m.think(), m.effort()));
        }
        return new ModelRoutes(profile, routes);
    }

    public Route of(Role role) {
        return routes.get(role);
    }

    public String profile() {
        return profile;
    }
}
