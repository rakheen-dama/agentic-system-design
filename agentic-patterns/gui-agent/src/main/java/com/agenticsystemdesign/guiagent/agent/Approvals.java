package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.Element;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.gateway.Message;
import com.agenticsystemdesign.guiagent.gateway.ToolCall;
import com.agenticsystemdesign.guiagent.run.Run;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The cards that wait for a person, each with the live browser and page it was made on. {@link #take} removes a card,
 * so of two decisions on one card only one finds it. A card nobody decides on is dropped after the hold, and its
 * browser closed. In memory: if the app dies, the card, the browser and the open page go together, and nothing has
 * been pressed.
 */
public class Approvals implements AutoCloseable {

    /**
     * Everything a decision needs: the element the card shows (and the guard will compare), the look it came from, the
     * row the press should leave, and the conversation so far, for the side without the pattern.
     */
    public record Held(Card card, Run run, Browser browser, Look look, Element element, String rowAfter,
                       boolean checks, List<Message> conversation, ToolCall call) { }

    private final Map<String, Held> held = new ConcurrentHashMap<>();
    private final ScheduledExecutorService expiry = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("card-expiry").factory());
    private final Duration hold;

    public Approvals(Duration hold) {
        this.hold = hold;
    }

    /** Makes the card and keeps the browser open for it. */
    public Card hold(Run run, Browser browser, Look look, Element element, String rowAfter, boolean checks,
                     List<Message> conversation, ToolCall call) {
        Card card = new Card(UUID.randomUUID().toString(), element.page(), element.name(), element.row(),
                Instant.now().plus(hold));
        held.put(card.id(), new Held(card, run, browser, look, element, rowAfter, checks, List.copyOf(conversation),
                call));
        expiry.schedule(() -> take(card.id()).ifPresent(gone -> gone.browser().close()),
                hold.toMillis(), TimeUnit.MILLISECONDS);
        return card;
    }

    /** At most once per card: the first caller gets it, every later one, and the expiry, find nothing. */
    public Optional<Held> take(String cardId) {
        return Optional.ofNullable(held.remove(cardId));
    }

    @Override
    public void close() {
        expiry.shutdownNow();
        held.keySet().forEach(id -> take(id).ifPresent(gone -> gone.browser().close()));
    }
}
