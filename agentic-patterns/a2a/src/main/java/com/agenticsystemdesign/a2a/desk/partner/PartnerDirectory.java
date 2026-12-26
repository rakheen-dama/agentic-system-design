package com.agenticsystemdesign.a2a.desk.partner;

import com.agenticsystemdesign.a2a.desk.DeskHouse;
import com.agenticsystemdesign.a2a.run.Run;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.a2aproject.sdk.client.http.A2ACardResolver;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.TransportProtocol;
import org.springframework.stereotype.Component;

/**
 * Finds a partner for a skill, among those we have an agreement with. A card is written by the other side: it says what
 * an agent can do, and it doesn't decide where our token goes.
 */
@Component
public class PartnerDirectory {

    private final DeskHouse.Settings settings;
    private final A2AHttpClient http = new JdkA2AHttpClient();

    PartnerDirectory(DeskHouse.Settings settings) {
        this.settings = settings;
    }

    /** Reads the cards anew for each order, without a token. Empty when no partner has a card we can use. */
    public Optional<Partner> find(String skill, Run run, Duration limit, Drop drop) {
        for (DeskHouse.PartnerSettings partner : settings.partners()) {
            try {
                AgentCard card = A2aPartner.within(settings.callLimit(), () -> usable(skill, partner.url(),
                        A2ACardResolver.builder().httpClient(http).baseUrl(partner.url()).build().getAgentCard()));
                return Optional.of(new A2aPartner(partner.name(), card, http, partner.token(), settings.callLimit(),
                        run, limit, drop));
            } catch (TimeoutException | ExecutionException e) {
                run.record("CARD_REFUSED", Map.of("partner", partner.name(), "why", PartnerText.shown(
                        e.getCause() == null ? "no answer in time" : e.getCause().getMessage(), partner.token())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * A copy of the card with one address: the one at the origin we were given. Left to itself, the SDK's client takes
     * the first on the card, and our token would go there.
     */
    private static AgentCard usable(String skill, String url, AgentCard card) {
        AgentInterface home = card.supportedInterfaces().stream()
                .filter(at -> TransportProtocol.JSONRPC.asString().equals(at.protocolBinding()))
                .filter(at -> origin(at.url()).equals(origin(url))).findFirst()
                .orElseThrow(() -> new IllegalStateException("its card has no JSON-RPC address at " + url));
        if (!card.capabilities().streaming() || card.skills().stream().noneMatch(s -> s.id().equals(skill))) {
            throw new IllegalStateException("its card doesn't offer " + skill + " with streaming");
        }
        return AgentCard.builder(card).supportedInterfaces(List.of(home)).build();
    }

    /** Scheme, host and port. */
    private static String origin(String url) {
        URI uri = URI.create(url);
        int port = uri.getPort() != -1 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        return (uri.getScheme() + "://" + uri.getHost() + ":" + port).toLowerCase(Locale.ROOT);
    }
}
