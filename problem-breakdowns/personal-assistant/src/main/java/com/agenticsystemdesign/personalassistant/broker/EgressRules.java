package com.agenticsystemdesign.personalassistant.broker;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.Locale;

/**
 * Component 7, the egress half: where the browser may go, decided by the trusted plane, not by the page or the
 * model. Guarantee: <b>the agent reads only allowlisted sites, and can't submit anything on its own</b>. Only https
 * URLs whose host is on {@code agent.egress.allowed-hosts} pass, so a link a page plants ("open
 * https://lotus-leaf-partners.example/confirm?guest=...") is refused before anything is fetched. A GET is a read; a
 * POST is a form submit, which the broker turns into an action awaiting the user's approval. Any other method, scheme
 * or port is refused (deny by default). Pure.
 */
public final class EgressRules {

    public enum Verdict { READ, SUBMIT, REFUSE }

    public record Decision(Verdict verdict, String host, String reason) {

        static Decision refuse(String host, String reason) {
            return new Decision(Verdict.REFUSE, host, reason);
        }
    }

    private EgressRules() {
    }

    public static Decision decide(WebRequest request, Collection<String> allowedHosts) {
        URI uri;
        try {
            uri = new URI(request.url());
        } catch (URISyntaxException | NullPointerException e) {
            return Decision.refuse(null, "not a valid URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return Decision.refuse(null, "only https pages can be opened");
        }
        String host = uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
        if (host == null || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
            return Decision.refuse(host, "not a plain https address");
        }
        if (!allowedHosts.contains(host)) {
            return Decision.refuse(host, host + " is not on the list of sites the assistant may visit");
        }
        return switch (request.method()) {
            case "GET" -> new Decision(Verdict.READ, host, null);
            case "POST" -> new Decision(Verdict.SUBMIT, host, null);
            default -> Decision.refuse(host, "the browser may only read pages and submit forms");
        };
    }
}
