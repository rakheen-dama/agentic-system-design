package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.host.ToolCard.Status;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Which tools a person has approved, each as one exact definition on one server. Nothing is approved to begin with, and
 * an approval ends at the first sign that the server changed the tool: only a person can bring it back, also when the
 * server returns to the old text. In memory, so a restart forgets approvals and never invents one.
 */
public final class Approvals {

    /** @param noAnswer servers that couldn't be asked just now, with the reason */
    public record Review(List<ToolCard> tools, List<String> noAnswer) { }

    private record Shown(ServerConnection server, Tool tool) { }

    private final List<ServerConnection> servers;
    private final Map<String, Shown> shown = new HashMap<>();         // by fingerprint, from the last review
    private final Map<String, Approval> current = new LinkedHashMap<>(); // by prefixed name
    private final Set<String> held = new HashSet<>();                 // names in current

    public Approvals(List<ServerConnection> servers) {
        if (servers.stream().map(ServerConnection::id).distinct().count() < servers.size()) {
            throw new IllegalArgumentException("two servers have the same id");
        }
        this.servers = List.copyOf(servers);
    }

    List<ServerConnection> servers() {
        return servers;
    }

    /** Asks every server what it offers now. This is the list a person decides on; the model never reads it. */
    public Review review() {
        List<Shown> tools = new ArrayList<>();
        List<String> noAnswer = new ArrayList<>();
        List<ServerConnection> unread = new ArrayList<>();
        for (ServerConnection server : servers) {
            try {
                server.list().forEach(tool -> tools.add(new Shown(server, tool)));
            } catch (ServerException e) {
                noAnswer.add(e.getMessage());
                unread.add(server);
            }
        }
        synchronized (this) {
            // As in a call: what can't be read now can't be compared, so it isn't trusted either.
            current.values().stream().filter(approval -> unread.contains(approval.server())).toList()
                    .forEach(this::hold);
            shown.clear();
            return new Review(tools.stream().map(this::card).toList(), noAnswer);
        }
    }

    private ToolCard card(Shown seen) {
        String fingerprint = seen.server().fingerprint(seen.tool());
        shown.put(fingerprint, seen);
        Approval approval = current.get(seen.server().prefixed(seen.tool()));
        if (approval == null) {
            return ToolCard.of(seen.server(), seen.tool(), Status.NEW, null);
        }
        if (!approval.fingerprint().equals(fingerprint)) {
            hold(approval); // a mismatch is one wherever it shows
        }
        return ToolCard.of(seen.server(), seen.tool(), usable(approval) ? Status.APPROVED : Status.CHANGED,
                approval.tool());
    }

    /**
     * Approves the definition that the last review showed under this fingerprint. It isn't fetched again: it may have
     * changed in the meantime, and the person decided on what they read.
     *
     * @throws NoSuchElementException when the last review didn't show it
     */
    public synchronized ToolCard approve(String fingerprint) {
        Shown seen = shown.get(fingerprint);
        if (seen == null) {
            throw new NoSuchElementException("the last review didn't show this fingerprint: look again");
        }
        Approval approval = new Approval(seen.server(), seen.tool(), fingerprint);
        Approval before = current.get(approval.name());
        if (before == null || !usable(before) || !before.fingerprint().equals(fingerprint)) {
            current.put(approval.name(), approval);
            held.remove(approval.name());
        }
        return ToolCard.of(seen.server(), seen.tool(), Status.APPROVED, null);
    }

    /** The approvals that stand, held back or not. */
    public synchronized List<Approval> all() {
        return List.copyOf(current.values());
    }

    /** Whether a call may be tried: this very approval still stands, and nobody has seen a mismatch. */
    public synchronized boolean usable(Approval approval) {
        return current.get(approval.name()) == approval && !held.contains(approval.name());
    }

    /** Ends this approval. A newer one for the same name, approved in the meantime, isn't touched. */
    public synchronized void hold(Approval approval) {
        if (current.get(approval.name()) == approval) {
            held.add(approval.name());
        }
    }

    /** Forgets every approval. */
    public synchronized void reset() {
        shown.clear();
        current.clear();
        held.clear();
    }
}
