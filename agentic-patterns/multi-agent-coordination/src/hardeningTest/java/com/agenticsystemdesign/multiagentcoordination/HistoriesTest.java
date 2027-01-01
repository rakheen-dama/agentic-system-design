package com.agenticsystemdesign.multiagentcoordination;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Random evenings through the real loops of the three versions that write to the sheet: see {@link History}. */
class HistoriesTest {

    private static final int EACH = 1_000;

    static Stream<Arguments> settings() {
        return Stream.of(History.Setting.values()).flatMap(setting ->
                Stream.of(Version.TEAM, Version.IN_TURN, Version.ONE_READER).map(version -> Arguments.of(setting, version)));
    }

    @ParameterizedTest
    @MethodSource("settings")
    void whateverHappensThePlanIsRightOrSaysWhatIsOpen(History.Setting setting, Version version) throws Exception {
        Map<String, String> wrong = new TreeMap<>();
        int wroteAgain = 0;
        int byHand = 0;
        int calls = 0;
        for (int seed = 0; seed < EACH; seed++) {
            History history = new History(seed, setting, version);
            for (String one : history.run()) {
                wrong.putIfAbsent(one, "seed " + seed);
            }
            wroteAgain += history.sheWroteAgain() ? 1 : 0;
            byHand += history.aBookingByHandStands() ? 1 : 0;
            calls += history.callsMade();
        }
        assertThat(wrong).isEmpty();
        assertThat(calls).as("they did plan").isGreaterThanOrEqualTo(EACH);
        if (setting != History.Setting.QUIET) {
            assertThat(wroteAgain).as("she did write again").isGreaterThan(EACH / 10);
            assertThat(byHand).as("and a person did book").isGreaterThan(EACH / 100);
        }
    }
}
