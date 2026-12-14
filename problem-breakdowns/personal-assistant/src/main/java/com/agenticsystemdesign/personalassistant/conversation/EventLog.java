package com.agenticsystemdesign.personalassistant.conversation;

import java.util.List;
import java.util.Optional;

/**
 * Port (WP0): one user's conversation log, in the user's own database ({@link EventLogs#of}).
 *
 * <p>Guarantee: <b>seq order is commit order</b>. The next seq is taken with {@code UPDATE conversation ... RETURNING},
 * which holds the row's lock until commit, so a reader that saw seq N never later finds a smaller one committing.
 * A client that reconnects with {@code Last-Event-ID: N} replays {@link #after}{@code (N)} and misses nothing.
 */
public interface EventLog {

    /** Appends (or, for a dedupe key already used, returns the first append). Wakes the user's streams on commit. */
    Event append(EventDraft draft);

    List<Event> after(long seq);

    /** The last {@code n} events of these types, oldest first (the router's recent conversation). */
    List<Event> last(int n, List<EventType> types);

    Optional<Event> byDedupeKey(String dedupeKey);
}
