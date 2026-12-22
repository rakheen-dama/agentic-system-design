package com.agenticsystemdesign.resourceawareoptimization.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Price;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Retry;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine.SoldAs;
import com.agenticsystemdesign.resourceawareoptimization.orders.Product;
import com.agenticsystemdesign.resourceawareoptimization.queue.Reply.Service;
import com.agenticsystemdesign.resourceawareoptimization.queue.Reply.Status;
import com.agenticsystemdesign.resourceawareoptimization.read.OrderReader;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Step 5: spending less may lower the service, never the standard, and the reply says which service it was. */
class ReplyTest {

    private static final Order ORDER = new Order("Q-06", "Millgate Office Supplies",
            "The usual 10 ring binders, but no notebooks this time.", 10, 28_00);
    private static final double ENOUGH_FOR_FAST_ONLY = 0.001;
    private static final List<OrderLine> TEN_BOXES = List.of(new OrderLine(Product.RING_BINDER, 10, SoldAs.BOX));
    private static final String MISREAD = "{\"lines\": [{\"sku\": \"RB-A4\", \"quantity\": 10, \"sold_as\": \"BOX\"}]}";

    private final ScriptedModel model = new ScriptedModel().respondWith(request -> ScriptedModel.reply(MISREAD));
    private final ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
            new Retry(1, Duration.ZERO, Duration.ZERO));

    @Test
    void aCutBackAnswerSaysWhatWasCutAndNeverPassesAsAccepted() {
        Reply cheapOnly = reply(ENOUGH_FOR_FAST_ONLY);
        assertThat(cheapOnly.service()).isEqualTo(Service.CHEAP_ONLY);
        assertThat(cheapOnly.status()).as("the only reading there is, and it doesn't add up")
                .isEqualTo(Status.TO_PERSON);
        assertThat(cheapOnly.lines()).isEmpty();
        assertThat(cheapOnly.drafts()).containsExactly(TEN_BOXES);
        assertThat(cheapOnly.text()).startsWith("For a person: the lines come to 50 units, the form says 10 (FAST). "
                + "The second reading (THINK) was not bought: run ").endsWith("(shadow dollars)");

        model.enqueueReply("Sorry?");
        Reply nothingUsable = reply(ENOUGH_FOR_FAST_ONLY);
        assertThat(nothingUsable.service()).as("a reading was paid for").isEqualTo(Service.CHEAP_ONLY);
        assertThat(nothingUsable.drafts()).isEmpty();
        assertThat(nothingUsable.text()).startsWith("For a person: no usable reading: the reply isn't JSON (FAST).");

        Reply notRead = reply(0.000_01);
        assertThat(notRead.service()).isEqualTo(Service.NOT_READ);
        assertThat(notRead.status()).isEqualTo(Status.TO_PERSON);
        assertThat(notRead.text()).startsWith("For a person: not read. No reading by FAST could be bought: run ");

        Reply askedEveryone = reply(1.00);
        assertThat(askedEveryone.service()).as("nothing was cut back; the readings were just wrong")
                .isEqualTo(Service.FULL);
        assertThat(askedEveryone.status()).isEqualTo(Status.TO_PERSON);
        assertThat(askedEveryone.drafts()).containsExactly(TEN_BOXES, TEN_BOXES);

        model.enqueueReply(MISREAD.replace("BOX", "SINGLE"));
        Reply accepted = reply(ENOUGH_FOR_FAST_ONLY);
        assertThat(accepted.status()).isEqualTo(Status.ACCEPTED);
        assertThat(accepted.service()).as("a second reading wasn't needed, so nothing was cut").isEqualTo(Service.FULL);
        assertThat(accepted.text()).isEqualTo("Accepted: 10 A4 ring binders. Read by FAST.");
    }

    private Reply reply(double budgetUsd) {
        Tiers tiers = new Tiers(List.of(new Tier(Tier.Id.FAST, gateway, false, 300, 0.0),
                new Tier(Tier.Id.THINK, gateway, true, 5000, 0.0)));
        return new QueueRunner(tiers, new OrderReader())
                .run(new Run("run", budgetUsd, 48), List.of(ORDER), Policy.CASCADE).replies().getFirst();
    }
}
