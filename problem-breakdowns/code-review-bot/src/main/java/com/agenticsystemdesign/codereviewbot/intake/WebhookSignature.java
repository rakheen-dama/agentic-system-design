package com.agenticsystemdesign.codereviewbot.intake;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** GitHub signs each webhook's bytes with a shared secret: {@code X-Hub-Signature-256: sha256=<hmac>}. */
@Component
public class WebhookSignature {

    public static final String HEADER = "X-Hub-Signature-256";

    private final byte[] secret;

    WebhookSignature(AgentProperties properties) {
        String configured = properties.github().webhookSecret();
        if (configured == null || configured.isBlank()) {
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);   // only the fake GitHub in this process can sign
        } else {
            secret = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    public String sign(byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean matches(byte[] body, String signature) {
        return signature != null && MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
