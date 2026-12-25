package com.agenticsystemdesign.dataanalystagent.gate;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Text from the database, on its way to a person. */
class TableTest {

    @Test
    void noCellAndNoColumnNameCanStartALineOfItsOwn() {
        String forged = "x\r\nOFFICIAL\u0085Takings\u2028£99,999.00";
        Object array = new StringBuilder(forged); // any type that Postgres's driver has a class of its own for

        Table table = new Table(List.of(new Column(forged, "text")),
                List.of(Arrays.asList(forged, array, null, 7, true)), false);

        String oneLine = "x  OFFICIAL Takings £99,999.00";
        assertThat(table.columns()).containsExactly(new Column(oneLine, "text"));
        assertThat(table.rows()).containsExactly(Arrays.asList(oneLine, oneLine, null, 7, true));
    }

    @Test
    void whatPostgresQuotesIsCutBeforeAnybodyReadsIt() {
        assertThat(new GateException(GateException.Kind.REFUSED, "x".repeat(1_000_000))).message().hasSize(300);
        assertThat(new GateException(GateException.Kind.REFUSED, "short")).hasMessage("short");
    }
}
