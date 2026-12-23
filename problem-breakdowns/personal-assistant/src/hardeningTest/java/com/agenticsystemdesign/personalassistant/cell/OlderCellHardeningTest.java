package com.agenticsystemdesign.personalassistant.cell;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.broker.Broker;
import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import com.agenticsystemdesign.personalassistant.world.Persona;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

/** A user's database made by an earlier version of the app is brought up to date when it is opened, not only when made. */
class OlderCellHardeningTest extends AssistantTestSupport {

    private static final String COLUMNS = "select count(*) from information_schema.columns "
            + "where table_name = 'task_messages' and column_name = 'replay'";

    @Autowired DataSource controlDataSource;
    @Autowired ObjectProvider<Broker> broker;

    @Test
    void aCellFromBeforeTheLastMigrationGetsItAtTheNextStart() {
        Persona user = newUser();
        Cell cell = cellOf(user);
        cell.jdbc().sql("alter table task_messages drop column replay").update();       // as version 1 left it
        cell.jdbc().sql("delete from flyway_schema_history where version = '2'").update();

        var afterRestart = new CellRegistry(control, controlDataSource, broker);
        try {
            Cell reopened = afterRestart.cell(user.userId());
            assertThat(reopened.jdbc().sql(COLUMNS).query(Integer.class).single()).isEqualTo(1);
        } finally {
            afterRestart.destroy();
        }
    }
}
