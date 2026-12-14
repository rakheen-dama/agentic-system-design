package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Whether the Anthropic SDK will find a credential, checked at startup: the SDK builds a client without one and
 * fails only at the first call, which here would be minutes into an investigation. It resolves, in order, an API key,
 * an auth token, a named or active profile ({@code ant auth login}) and workload identity federation.
 */
final class AnthropicCredentials {

    private AnthropicCredentials() { }

    static boolean present(Map<String, String> env, Path home) {
        if (set(env, "ANTHROPIC_API_KEY") || set(env, "ANTHROPIC_AUTH_TOKEN") || set(env, "ANTHROPIC_PROFILE")
                || set(env, "ANTHROPIC_FEDERATION_RULE_ID")) {
            return true;
        }
        Path configDir = set(env, "ANTHROPIC_CONFIG_DIR") ? Path.of(env.get("ANTHROPIC_CONFIG_DIR"))
                : home.resolve(".config/anthropic");
        return Files.exists(configDir.resolve("active_config"));
    }

    private static boolean set(Map<String, String> env, String name) {
        String value = env.get(name);
        return value != null && !value.isBlank();
    }
}
