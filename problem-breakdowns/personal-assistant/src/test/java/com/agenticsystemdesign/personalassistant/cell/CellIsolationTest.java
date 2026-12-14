package com.agenticsystemdesign.personalassistant.cell;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.world.Persona;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Component 2, the user cell. The lesson: don't rely on well-written code to keep users apart; make another user's
 * data unreachable. Here each user's agent runs with a database role that can connect to that user's database only.
 */
class CellIsolationTest extends AssistantTestSupport {

    @Autowired TaskStores tasks;

    @Test
    void eachUsersAgentCanReachOnlyThatUsersDatabase() {
        Persona maya = newUser();
        Persona jordan = newUser();
        tasks.of(cellOf(maya)).create("dinner-1", "Find a dinner reservation for Friday");

        // Maya's task is in Maya's database; Jordan's cell, asked for the same id, finds an empty database.
        assertThat(tasks.of(cellOf(maya)).find("dinner-1")).isPresent();
        assertThat(tasks.of(cellOf(jordan)).find("dinner-1")).isEmpty();
        assertThat(tasks.of(cellOf(jordan)).recent(10)).isEmpty();

        // Asking Postgres directly: Jordan's role is refused at login to Maya's database (42501, permission denied)...
        var probe = cells.attemptConnect(jordan.userId(), cells.databaseOf(maya.userId()));
        assertThat(probe.connected()).isFalse();
        assertThat(probe.sqlState()).isEqualTo("42501");
        assertThat(probe.message()).contains("permission denied for database");

        // ...and to the control database, where the vault and the broker's actions live.
        var control = cells.attemptConnect(jordan.userId(), "assistant");
        assertThat(control.connected()).isFalse();
        assertThat(control.sqlState()).isEqualTo("42501");

        // Its own database, it can reach.
        assertThat(cells.attemptConnect(jordan.userId(), cells.databaseOf(jordan.userId())).connected()).isTrue();
    }
}
