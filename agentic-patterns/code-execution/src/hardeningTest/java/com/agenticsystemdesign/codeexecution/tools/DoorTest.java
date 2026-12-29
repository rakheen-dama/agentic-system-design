package com.agenticsystemdesign.codeexecution.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.sandbox.ScriptedSandbox;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The edges of the month: outside it an empty list would read like a quiet week. */
class DoorTest {

    private final Door door = new Door(Shop.TOOLS);

    @Test
    void theMonthEndsWhereItEnds() {
        assertThat(ask("2027-03-01", "2027-03-31").result()).isEqualTo(Shop.VAN.all());
        assertThat(ask("2027-03-31", "2027-03-31").result()).as("a day without a round").isEqualTo(List.of());
        for (String[] outside : new String[][] {{"2027-03-23", "2027-04-01"}, {"2027-02-28", "2027-03-05"},
                {"2027-04-06", "2027-04-09"}, {"2028-03-01", "2028-03-31"}}) {
            assertThat(ask(outside[0], outside[1]).refused()).as(outside[0]).startsWith("the van's app has March 2027 only");
        }
        assertThat(ask("2027-03-05", "2027-03-02").refused()).isEqualTo("last_day is before first_day");
        assertThat(ask("2027-3-2", "2027-03-05").refused()).startsWith("first_day must be YYYY-MM-DD");
        assertThat(ask("2027-02-30", "2027-03-05").refused()).startsWith("first_day must be YYYY-MM-DD");
    }

    @Test
    void aCustomerWhoIsLookedUpTwiceIsOneCustomer() {
        for (String customer : new String[] {"C-287", "C-287", "C-102"}) {
            assertThat(door.call("get_customer", JsonMapper.builder().build().createObjectNode().put("customer", customer)).refused())
                    .isNull();
        }
        assertThat(door.reads()).isEqualTo(new Reads(3, 0, 2, List.of()));
    }

    /** What one program read or was refused isn't the next one's. */
    @Test
    void everyProgramHasADoorOfItsOwn() {
        ScriptedSandbox.Program one = container -> {
            container.call("get_customer", Map.of("customer", "C-287"));
            container.call("get_customer", Map.of("customer", "everybody"));
            container.call("give_credit", Map.of());
            container.fail("Refused", 1);
        };
        Programs programs = new Programs(new ScriptedSandbox().then(one).then(one), Shop.TOOLS, Door::new);
        for (int i = 0; i < 2; i++) {
            Attempt attempt = programs.run("a = 1");
            assertThat(attempt.reads()).isEqualTo(new Reads(3, 0, 1,
                    List.of("customer must be an id such as C-214", "there is no such tool")));
            assertThat(attempt.stop()).as("the last refusal is the one that ended it").isEqualTo("Refused: there is no such tool");
        }
    }

    @Test
    void anAnswerThatNobodyCanCountIsABug() {
        Door other = new Door(List.of(new Tool("odd", List.of(), "str", "", given -> "text")));
        assertThatIllegalStateException().isThrownBy(() -> other.call("odd", null));
    }

    private Door.Reply ask(String first, String last) {
        return door.call("list_deliveries", JsonMapper.builder().build().createObjectNode().put("first_day", first)
                .put("last_day", last));
    }
}
