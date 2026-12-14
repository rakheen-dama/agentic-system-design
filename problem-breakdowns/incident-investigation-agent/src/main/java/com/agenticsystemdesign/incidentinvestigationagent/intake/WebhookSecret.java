package com.agenticsystemdesign.incidentinvestigationagent.intake;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/**
 * The webhook's HMAC key: {@code agent.intake.hmac-secret} ({@code ALERT_WEBHOOK_SECRET}), or a random key per start
 * when blank (then only the in-process demo can sign). Never logged: this class has no getter for it.
 */
@Component
public class WebhookSecret {

    private final byte[] key;

    WebhookSecret(AgentProperties properties) {
        String configured = properties.intake().hmacSecret();
        if (configured == null || configured.isBlank()) {
            key = new byte[32];
            new SecureRandom().nextBytes(key);
        } else {
            key = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    public String sign(byte[] body) {
        return AlertSignature.sign(key, body);
    }

    public boolean verify(byte[] body, String header) {
        return AlertSignature.verify(key, body, header);
    }

    @Override
    public String toString() {
        return "WebhookSecret[****]";
    }
}
