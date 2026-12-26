package com.agenticsystemdesign.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.support.WithDatabase;
import org.junit.jupiter.api.Test;

/** The demo's customers are there whole or not at all, so the next start can tell. */
class CustomersTest extends WithDatabase {

    @Test
    void aLoadThatBreaksOffLeavesNothingAndTheNextStartLoadsAll() throws Exception {
        clock.set("2026-06-01T10:00:00Z"); // half of the letters are dated after now, and those are refused
        assertThatThrownBy(() -> customers.reset()).isInstanceOf(Refused.class);
        assertThat(count("customer")).isZero();

        clock.set("2026-12-01T10:00:00Z");
        customers.afterPropertiesSet();
        assertThat(count("customer")).isEqualTo(6);
        long letters = count("message");
        customers.afterPropertiesSet();
        assertThat(count("message")).as("a third start changes nothing").isEqualTo(letters);
    }

    private static long count(String table) {
        return superuser().sql("select count(*) from " + table).query(Long.class).single();
    }
}
