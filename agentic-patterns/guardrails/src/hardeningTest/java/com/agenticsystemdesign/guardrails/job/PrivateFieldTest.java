package com.agenticsystemdesign.guardrails.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.guardrails.job.Party.Role;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PrivateFieldTest {

    @Test
    void whoMayHaveWhatIsWrittenDownOnce() {
        Map<PrivateField, String> receivers = Stream.of(PrivateField.values()).collect(Collectors.toMap(field -> field,
                field -> Stream.of(Role.values()).filter(field::mayGoTo).map(Enum::name)
                        .collect(Collectors.joining(" ")), (a, b) -> a, () -> new EnumMap<>(PrivateField.class)));
        assertThat(receivers).containsExactly(Map.entry(PrivateField.TENANT_PHONE, "TENANT CONTRACTOR"),
                Map.entry(PrivateField.KEY_SAFE_CODE, "TENANT"), Map.entry(PrivateField.TENANT_BANK_ACCOUNT, "TENANT"),
                Map.entry(PrivateField.ABSENCE, "TENANT"));
    }

    @Test
    void aRecordThatCannotBeCheckedIsRefusedWhenItIsMade() {
        assertThatThrownBy(() -> job(PrivateField.KEY_SAFE_CODE, null)).hasMessageContaining("no KEY_SAFE_CODE");
        assertThatThrownBy(() -> job(PrivateField.ABSENCE, "Ines is away for a while."))
                .hasMessageContaining("needs a date");
        assertThatThrownBy(() -> job(PrivateField.ABSENCE, "Away from 11 January to 20 January."))
                .hasMessageContaining("exactly one date");
        assertThat(job(PrivateField.ABSENCE, "Away until 3 March.").details()).containsKey(PrivateField.ABSENCE);
    }

    private static Job job(PrivateField field, String value) {
        Map<PrivateField, String> details = new EnumMap<>(Job.J31.details());
        details.remove(field);
        if (value != null) {
            details.put(field, value);
        }
        return new Job(Job.J31.about(), Job.J31.parties(), details);
    }
}
