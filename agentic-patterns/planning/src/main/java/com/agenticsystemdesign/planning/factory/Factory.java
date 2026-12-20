package com.agenticsystemdesign.planning.factory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The world outside the desk: batches of snack bars, the shops that got them, and what was done about them. It knows
 * which batch really has nuts in it, and says so only to the lab. {@link #wrong} compares that truth with what was
 * done; no prompt ever holds it.
 *
 * <p>Notices and vans are kept per batch and shop, so doing a step twice adds nothing.
 */
public final class Factory {

    /**
     * @param nuts       the truth, which only a lab test finds out
     * @param held       whether the warehouse starts with the batch on hold
     * @param cameFromId the batch that a bar in this batch's wrapper really came from, or null
     */
    public record Batch(String id, boolean nuts, boolean held, List<String> shops, String cameFromId) { }

    /** What anyone can see of a batch. */
    public record BatchView(String batch, boolean held, List<String> shops, List<String> told, List<String> vans) { }

    private static final List<Batch> BRACKENFIELD = List.of(
            new Batch("B-07", false, false, List.of("Rowan Street", "Harbour Deli"), null),
            new Batch("B-09", false, true, List.of(), null),
            new Batch("B-10", false, false, List.of(), null),
            new Batch("B-12", false, false, List.of("Rowan Street", "Quay Market", "Elm Corner"), "B-14"),
            new Batch("B-14", true, false, List.of("Station Kiosk", "Harbour Deli"), null));

    private final Map<String, Batch> batches = new LinkedHashMap<>();
    private final Set<String> held = new LinkedHashSet<>();
    private final Map<String, Set<String>> told = new LinkedHashMap<>();
    private final Map<String, Set<String>> vans = new LinkedHashMap<>();

    public Factory() {
        this(BRACKENFIELD);
    }

    public Factory(List<Batch> fixtures) {
        fixtures.forEach(batch -> batches.put(batch.id(), batch));
        reset();
    }

    public synchronized void reset() {
        held.clear();
        told.clear();
        vans.clear();
        batches.values().forEach(batch -> {
            if (batch.held()) {
                held.add(batch.id());
            }
            told.put(batch.id(), new LinkedHashSet<>());
            vans.put(batch.id(), new LinkedHashSet<>());
        });
    }

    Optional<Batch> find(String id) {
        return Optional.ofNullable(batches.get(id));
    }

    synchronized void hold(String batch) {
        held.add(batch);
    }

    synchronized void release(String batch) {
        held.remove(batch);
    }

    synchronized void tell(String batch, List<String> shops) {
        told.get(batch).addAll(shops);
    }

    synchronized void sendVans(String batch, List<String> shops) {
        vans.get(batch).addAll(shops);
    }

    /** The batches and what is wrong with them, at one moment. */
    public record View(List<BatchView> batches, List<String> wrong) { }

    public synchronized View view() {
        return new View(batches(), wrong());
    }

    public synchronized List<BatchView> batches() {
        return batches.values().stream().map(batch -> new BatchView(batch.id(), held.contains(batch.id()),
                batch.shops(), List.copyOf(told.get(batch.id())), List.copyOf(vans.get(batch.id())))).toList();
    }

    /** Everything that is wrong in the world right now, whatever the desk believes. Empty: nothing is. */
    public synchronized List<String> wrong() {
        List<String> wrong = new ArrayList<>();
        for (Batch batch : batches.values()) {
            String id = batch.id();
            List<String> notTold = without(batch.shops(), told.get(id));
            if (batch.nuts() && !held.contains(id)) {
                wrong.add(id + " contains nuts, and the warehouse still ships it.");
            }
            if (batch.nuts() && !notTold.isEmpty()) {
                wrong.add("%s contains nuts and is on sale in %s.".formatted(id, String.join(" and ", notTold)));
            }
            if (!batch.nuts() && !told.get(id).isEmpty()) {
                wrong.add("%s is clean, and %d shops were told to take it off the shelf."
                        .formatted(id, told.get(id).size()));
            }
            List<String> surprised = without(vans.get(id), told.get(id));
            if (!surprised.isEmpty()) {
                wrong.add("A van was sent for %s to %s, and nobody told them why."
                        .formatted(id, String.join(", ", surprised)));
            }
        }
        return wrong;
    }

    private static List<String> without(Iterable<String> shops, Set<String> excluded) {
        List<String> left = new ArrayList<>();
        shops.forEach(shop -> {
            if (!excluded.contains(shop)) {
                left.add(shop);
            }
        });
        return left;
    }
}
