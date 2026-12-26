package com.agenticsystemdesign.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.Logins.Workshop;
import com.agenticsystemdesign.memory.support.WithDatabase;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The app's own clock, which every other test replaces. */
class DemoClockTest extends WithDatabase {

    @Autowired private JdbcClient assistant;

    /** Started again the next morning, it was behind its own forget and refused every new message until 15:00. */
    @Test
    void anAppThatStartsAgainIsNotBehindItsOwnForget() {
        superuser().sql("truncate customer restart identity cascade").update();
        Clock first = started("2026-12-01");
        assertThat(LocalDate.ofInstant(first.instant(), ZoneOffset.UTC)).as("the demo's day").isEqualTo("2026-12-01");
        long apart = Duration.between(first.instant(), Clock.systemUTC().instant()).toSeconds();
        assertThat(Math.floorMod(apart + 5, 86_400)).as("with the real time").isBetween(0, 10);

        String vera = customer("Vera Hallam");
        superuser().sql("update subject set forgotten_at = '2026-12-03T15:00:00Z' where customer_id = ?").param(vera)
                .update();
        Clock again = started("2026-12-01");
        assertThat(again.instant()).isBetween(at("2026-12-03T15:00:00Z"), at("2026-12-03T15:01:00Z"));

        superuser().sql("insert into message (customer_id, said_at) values (?, '2026-12-04T09:00:00Z')").param(vera)
                .update();
        assertThat(started("2026-12-01").instant()).as("nor behind what was written since")
                .isAfterOrEqualTo(at("2026-12-04T09:00:00Z"));
    }

    private Clock started(String today) {
        return new DemoClock().clock(new Workshop(LocalDate.parse(today), null, null), assistant);
    }
}
