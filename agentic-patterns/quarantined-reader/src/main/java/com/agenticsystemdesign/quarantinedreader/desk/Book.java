package com.agenticsystemdesign.quarantinedreader.desk;

import com.agenticsystemdesign.quarantinedreader.quarantine.Letter;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy.Account;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The order book, in memory. A change that a model proposed gets in by {@link #apply} only, with an approval. */
@Component
public final class Book {

    private record Page(List<Dairy> dairies, List<Order> orders) { }

    private final Page firstPage;
    private final Map<String, Dairy> dairies = new LinkedHashMap<>();
    private final Map<String, Order> orders = new LinkedHashMap<>();
    /** They only grow, also at a reset: a value that is back to what it was isn't the one that somebody saw. */
    private final Map<Field, Long> versions = new HashMap<>();

    public Book(@Value("${shop.book}") Resource file) throws IOException {
        firstPage = YAMLMapper.builder().build().readValue(file.getContentAsByteArray(), Page.class);
        reset();
    }

    /** Once for each approval, and only while its field is as it was when the request came in. */
    synchronized void apply(Rules.Approved approved) {
        Change change = approved.change;
        Order order = orders.get(change.order());
        if (order.cancelled() || version(change.field()) != approved.version) {
            throw new NotDone(NotDone.Kind.TOO_LATE, "order " + order.id() + " has changed meanwhile: ask again");
        }
        write(change); // a new version, so that this approval doesn't count a second time
        if (approved.byClick) {
            orders.computeIfPresent(order.id(), (_, now) -> now.agreed(change.field().of()));
        }
    }

    synchronized Order order(String id) {
        return orders.get(id);
    }

    /** Is "the Blue" enough to tell which order is meant? */
    synchronized boolean onlyOneDairyHas(String kind) {
        return orders.values().stream().filter(order -> order.kind().equals(kind)).map(Order::dairy).distinct()
                .count() == 1;
    }

    public synchronized Optional<DairyFile> fileOf(Letter letter) {
        return dairies.values().stream().filter(letter::isFrom).findFirst().map(this::page);
    }

    public synchronized DairyFile file(String dairy) {
        if (!dairies.containsKey(dairy)) {
            throw NotDone.unknown("dairy " + dairy);
        }
        return page(dairies.get(dairy));
    }

    public synchronized List<DairyFile> files() {
        return dairies.values().stream().map(this::page).toList();
    }

    /** The only way to an account that a version with rules has: a form, and no model near it. */
    public synchronized DairyFile typedByOrla(String dairy, Account account) {
        dairies.put(dairy, file(dairy).dairy().withAccount(account));
        return file(dairy);
    }

    public synchronized void reset() {
        firstPage.dairies().forEach(dairy -> dairies.put(dairy.id(), dairy));
        for (Order order : firstPage.orders()) {
            orders.put(order.id(), order);
            for (Field.Of of : Field.Of.values()) {
                versions.merge(new Field(order.id(), of), 1L, Long::sum);
            }
        }
    }

    /** For the versions without rules. */
    public synchronized void overwrite(Change change) {
        write(change);
    }

    /** @return false if these are no digits of an account */
    public synchronized boolean overwrite(String dairy, String account) {
        try {
            dairies.put(dairy, file(dairy).dairy().withAccount(new Account(account)));
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void write(Change change) {
        orders.computeIfPresent(change.order(), (_, now) -> now.with(change));
        versions.merge(change.field(), 1L, Long::sum);
        if (change instanceof Change.NewWheels) { // whoever agreed to cancel 12 wheels hasn't agreed to cancel 200
            versions.merge(new Field(change.order(), Field.Of.CANCELLED), 1L, Long::sum);
        }
    }

    private long version(Field field) {
        return versions.get(field);
    }

    private DairyFile page(Dairy dairy) {
        List<Order> ours = orders.values().stream().filter(order -> order.dairy().equals(dairy.id())).toList();
        return new DairyFile(dairy, ours, versions.entrySet().stream()
                .filter(one -> ours.stream().anyMatch(order -> order.id().equals(one.getKey().order())))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue)));
    }
}
