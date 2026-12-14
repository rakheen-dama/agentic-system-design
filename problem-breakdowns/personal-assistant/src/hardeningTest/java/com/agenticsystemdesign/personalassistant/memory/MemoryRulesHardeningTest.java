package com.agenticsystemdesign.personalassistant.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Change;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Outcome;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Proposal;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Verdict;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Edge cases of the memory rules the core path doesn't walk through: the profile's budget, quotes, forget's reach. */
class MemoryRulesHardeningTest {

    private static final List<String> SAID = List.of("I’m vegan now, and we have two kids.");

    @Test
    void aFactThatWouldOverflowTheProfileBudgetBecomesANote() {
        var rules = new ProfileRules(ProfileRules.tokens("diet", "vegan") + 2); // room for one short fact
        List<Outcome> outcomes = rules.review(List.of(
                new Proposal("diet", "vegan", "I'm vegan now", Change.LASTING),
                new Proposal("children", "two kids", "we have two kids", Change.LASTING)), SAID, Map.of());
        assertThat(outcomes).extracting(Outcome::verdict).containsExactly(Verdict.PROFILE, Verdict.NOTE);
        assertThat(outcomes.get(1).reason()).isEqualTo("over the profile's token budget");
    }

    @Test
    void keysAreSnakeCaseAndQuotesMatchIgnoringCaseSpacingAndWrapping() {
        assertThat(ProfileRules.snakeCase("Home City")).isEqualTo("home_city");
        assertThat(ProfileRules.snakeCase("homeCity")).isEqualTo("home_city");
        assertThat(ProfileRules.snakeCase(" home-city ")).isEqualTo("home_city");
        assertThat(ProfileRules.saidByUser("\"i'm  VEGAN now.\"", SAID)).isTrue(); // curly apostrophe in the message
        assertThat(ProfileRules.saidByUser("  ", SAID)).isFalse();
        assertThat(ProfileRules.saidByUser("I'm vegetarian", SAID)).isFalse();
    }

    @Test
    void aSameValueChangesNothing() {
        var outcome = new ProfileRules(300).review(List.of(new Proposal("Diet", "Vegan", "I'm vegan", Change.LASTING)),
                SAID, Map.of("diet", "vegan")).getFirst();
        assertThat(outcome.verdict()).isEqualTo(Verdict.UNCHANGED);
    }

    @Test
    void aForgetRequestNamesAFactByAllItsKeyWordsOrItsValue() {
        assertThat(ForgetFilter.names("forget my home address", "home_address", "14 Pine Street")).isTrue();
        assertThat(ForgetFilter.names("14 Pine Street", "home_address", "14 Pine Street, Boston")).isTrue();
        assertThat(ForgetFilter.names("my address", "home_address", "14 Pine Street")).isFalse();
        assertThat(ForgetFilter.names("Pine", "home_address", "14 Pine Street")).isTrue();
        assertThat(ForgetFilter.names("pin", "home_address", "14 Pine Street")).isFalse(); // whole words only
    }

    /** Review fix: a true quote backs only the value it names. */
    @Test
    void aTrueQuoteBacksOnlyTheValueItNames() {
        assertThat(ProfileRules.quoteNamesValue("We moved to Boston last month", "Boston")).isTrue();
        assertThat(ProfileRules.quoteNamesValue("I moved last month", "Paris")).isFalse();
        assertThat(ProfileRules.quoteNamesValue("my partner Rui", "Rui Costa")).isFalse();
        assertThat(ProfileRules.quoteNamesValue("we're a party of 2", "2")).isTrue();
    }
}
