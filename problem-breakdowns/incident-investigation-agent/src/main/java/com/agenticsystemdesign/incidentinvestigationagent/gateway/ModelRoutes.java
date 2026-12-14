package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.Context;
import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.RoleModel;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Which adapter answers each {@link Role}, for every configured profile ({@code agent.model.profiles}): an
 * investigation runs on the profile frozen in its version, so the evals can compare profiles side by side. Built
 * once at startup. The active profile ({@code agent.model.profile}) must be complete and runnable, or the app refuses
 * to start; another profile that sends a role to Anthropic without a credential is kept as refused, with its reason,
 * and refused when a run asks for it. Nothing falls back silently to another provider. Each route carries its role's
 * {@link ContextBudget}, checked here at startup.
 */
public final class ModelRoutes {

    /** One role's adapter, how the profile says to run it, and its context budget. */
    public record Route(ModelAdapter adapter, boolean think, String effort, ContextBudget budget) { }

    private final String profile;
    private final Map<String, Map<Role, Route>> routes;
    private final Map<String, String> refused;

    private ModelRoutes(String profile, Map<String, Map<Role, Route>> routes, Map<String, String> refused) {
        this.profile = profile;
        this.routes = routes;
        this.refused = refused;
    }

    /**
     * @param profile         the active profile, checked strictly
     * @param tables          every profile's roles ({@code agent.model.profiles})
     * @param adapterFor      makes (or reuses) the adapter for a provider and model
     * @param hasAnthropicKey whether an Anthropic credential is available
     * @param defaults        {@code agent.context}: the budget where a role's entry sets none
     */
    public static ModelRoutes build(String profile, Map<String, Map<String, RoleModel>> tables,
                                    Function<RoleModel, ModelAdapter> adapterFor, boolean hasAnthropicKey,
                                    Context defaults) {
        if (tables == null || tables.get(profile) == null) {
            throw new IllegalStateException("No model profile '" + profile + "' under agent.model.profiles");
        }
        Map<String, Map<Role, Route>> routes = new LinkedHashMap<>();
        Map<String, String> refused = new LinkedHashMap<>();
        tables.forEach((name, table) -> {
            table.forEach((role, m) -> budget(name, role, m, defaults)); // every profile's, even one refused below
            List<String> onAnthropic = Arrays.stream(Role.values())
                    .filter(r -> table.get(r.key()) != null && "anthropic".equals(table.get(r.key()).provider()))
                    .map(Role::name).toList();
            if (!onAnthropic.isEmpty() && !hasAnthropicKey) {
                String why = ("Model profile '%s' sends %s to Anthropic, but no Anthropic credential is set "
                        + "(ANTHROPIC_API_KEY, ANTHROPIC_AUTH_TOKEN or `ant auth login`). Set one, or run every role "
                        + "locally with AGENT_MODEL_PROFILE=all-local.").formatted(name, onAnthropic);
                if (name.equals(profile)) {
                    throw new IllegalStateException(why);
                }
                refused.put(name, why);
                return;
            }
            Map<Role, Route> roles = new EnumMap<>(Role.class);
            for (Role role : Role.values()) {
                RoleModel m = table.get(role.key());
                if (m == null) {
                    throw new IllegalStateException("Model profile '" + name + "' has no entry for role "
                            + role.key());
                }
                roles.put(role, new Route(adapterFor.apply(m), m.think(), m.effort(),
                        budget(name, role.key(), m, defaults)));
            }
            routes.put(name, roles);
        });
        return new ModelRoutes(profile, routes, refused);
    }

    private static ContextBudget budget(String profile, String role, RoleModel m, Context defaults) {
        try {
            return m.budget(defaults);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Model profile '%s', role %s: %s".formatted(profile, role,
                    e.getMessage()), e);
        }
    }

    /** The active profile's route. */
    public Route of(Role role) {
        return of(profile, role);
    }

    /** {@code profile}'s route, after {@link #require}. */
    public Route of(String profile, Role role) {
        require(profile);
        return routes.get(profile).get(role);
    }

    /** @throws ModelUnavailableException if the profile isn't configured, or was refused at startup (and why) */
    public void require(String profile) {
        if (refused.containsKey(profile)) {
            throw new ModelUnavailableException(refused.get(profile), null);
        }
        if (!routes.containsKey(profile)) {
            throw new ModelUnavailableException("No model profile '" + profile + "'; configured: "
                    + routes.keySet(), null);
        }
    }

    /** Every runnable profile's routes (the gateway prices them all at startup; the eval report names the models). */
    public Map<String, Map<Role, Route>> runnable() {
        return routes;
    }

    public String profile() {
        return profile;
    }
}
