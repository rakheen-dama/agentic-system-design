package com.agenticsystemdesign.codeexecution.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.codeexecution.Shop;
import java.util.List;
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
    void anAnswerThatNobodyCanCountIsABug() {
        Door other = new Door(List.of(new Tool("odd", List.of(), "str", "", given -> "text")));
        assertThatIllegalStateException().isThrownBy(() -> other.call("odd", null));
    }

    private Door.Reply ask(String first, String last) {
        return door.call("list_deliveries", JsonMapper.builder().build().createObjectNode().put("first_day", first)
                .put("last_day", last));
    }
}
