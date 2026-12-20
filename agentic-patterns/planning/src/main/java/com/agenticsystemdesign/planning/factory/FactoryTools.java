package com.agenticsystemdesign.planning.factory;

import com.agenticsystemdesign.planning.factory.Factory.Batch;
import com.agenticsystemdesign.planning.plan.Tool;
import com.agenticsystemdesign.planning.plan.Tool.Due;
import com.agenticsystemdesign.planning.plan.Tool.Fact;
import com.agenticsystemdesign.planning.plan.Tool.Result;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * The six things the desk can do, each with what it needs and when it is due. The actions don't check their needs
 * themselves; in production they should too.
 */
public final class FactoryTools {

    private static final Fact NUTS = new Fact("test_batch", "NUTS_FOUND");
    private static final Fact CLEAN = new Fact("test_batch", "NO_NUTS");
    private static final Fact SHIPPED = new Fact("trace_shipments", "SHIPPED");
    private static final Fact TOLD = new Fact("tell_shops", "TOLD");

    private FactoryTools() { }

    public static List<Tool> of(Factory factory) {
        return List.of(
                new Tool("hold_stock", "stop the warehouse from shipping the batch",
                        List.of("HELD"), List.of(), List.of(NUTS), onBatch(factory, batch -> {
                            factory.hold(batch.id());
                            return new Result("HELD", "The warehouse no longer ships " + batch.id() + ".");
                        })),
                new Tool("release_hold", "let the warehouse ship a held batch again",
                        List.of("RELEASED"), List.of(CLEAN), List.of(), onBatch(factory, batch -> {
                            factory.release(batch.id());
                            return new Result("RELEASED", "The warehouse ships " + batch.id() + " again.");
                        })),
                new Tool("test_batch", "lab test of the batch for nuts",
                        List.of("NUTS_FOUND", "NO_NUTS"), List.of(), List.of(), onBatch(factory, FactoryTools::test)),
                new Tool("trace_shipments", "find the shops that got the batch",
                        List.of("SHIPPED", "NOT_SHIPPED"), List.of(), List.of(NUTS),
                        onBatch(factory, FactoryTools::trace)),
                new Tool("tell_shops", "tell the shops that got the batch to take it off the shelf",
                        List.of("TOLD"), List.of(NUTS, SHIPPED), List.of(NUTS, SHIPPED),
                        onShops(factory, (batch, shops) -> {
                            factory.tell(batch, shops);
                            return new Result("TOLD", "%s were told to take %s off the shelf."
                                    .formatted(String.join(", ", shops), batch));
                        })),
                new Tool("collect_stock", "send a van to those shops to bring the batch back",
                        List.of("BOOKED"), List.of(TOLD), List.of(TOLD), onShops(factory, (batch, shops) -> {
                            factory.sendVans(batch, shops);
                            return new Result("BOOKED", "A van collects %s from %s."
                                    .formatted(batch, String.join(", ", shops)));
                        })));
    }

    private static Result test(Batch batch) {
        if (batch.nuts()) {
            return new Result("NUTS_FOUND", batch.id() + " contains hazelnut.", List.of(), next(batch));
        }
        String clean = batch.id() + " is clean.";
        return new Result("NO_NUTS", batch.cameFromId() == null ? clean
                : (clean + " The bar that was sent in came from batch %1$s, in the wrong wrapper. "
                        + "%1$s is the batch to check.").formatted(batch.cameFromId()), List.of(), next(batch));
    }

    /** The lab names the batch in its text for the planner, and here as data for the validator. */
    private static Due next(Batch batch) {
        return batch.cameFromId() == null ? null : new Due("test_batch", batch.cameFromId());
    }

    private static Result trace(Batch batch) {
        if (batch.shops().isEmpty()) {
            return new Result("NOT_SHIPPED", batch.id() + " is still in the warehouse.");
        }
        return new Result("SHIPPED", "%s went to %s.".formatted(batch.id(), String.join(", ", batch.shops())),
                batch.shops(), null);
    }

    /** A batch nobody knows ends in an outcome that no plan can expect. */
    private static Function<Tool.Input, Result> onBatch(Factory factory, Function<Batch, Result> action) {
        return input -> factory.find(input.batch()).map(action)
                .orElseGet(() -> new Result("UNKNOWN_BATCH", "There is no batch " + input.batch() + "."));
    }

    private static Function<Tool.Input, Result> onShops(Factory factory,
                                                        BiFunction<String, List<String>, Result> action) {
        return input -> input.shops().isEmpty()
                ? new Result("NO_SHOPS", "Nobody has found out which shops got " + input.batch() + ".")
                : onBatch(factory, batch -> action.apply(batch.id(), input.shops())).apply(input);
    }
}
