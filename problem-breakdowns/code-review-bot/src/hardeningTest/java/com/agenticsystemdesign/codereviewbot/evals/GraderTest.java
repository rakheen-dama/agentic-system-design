package com.agenticsystemdesign.codereviewbot.evals;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.evals.BenchmarkCase.Claim;
import com.agenticsystemdesign.codereviewbot.evals.Grader.Grade;
import com.agenticsystemdesign.codereviewbot.findings.Finding;
import com.agenticsystemdesign.codereviewbot.findings.Finding.Evidence;
import com.agenticsystemdesign.codereviewbot.findings.Finding.Severity;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Being in the right file isn't being right: only the other file a bug breaks tells it apart without a person. */
class GraderTest {

    private static final BenchmarkCase CASE = new BenchmarkCase("c", "TUNING", "r", "b", "h",
            new Claim("Rent.java", Set.of("Rent.java", "Invoice.java")), null);

    @Test
    void aFindingThatOnlyCitesTheChangedFileWaitsForAPerson() {
        Finding vague = citing("Rent.java");
        assertThat(Grader.grade(CASE, vague, null)).isEqualTo(Grade.NEEDS_A_PERSON);
        assertThat(Grader.finds(CASE, vague, null)).isFalse();
        assertThat(Grader.finds(CASE, vague, true)).isTrue();

        assertThat(Grader.grade(CASE, citing("Invoice.java"), null)).isEqualTo(Grade.REAL);
        assertThat(Grader.finds(CASE, citing("Invoice.java"), null)).isTrue();
        assertThat(Grader.finds(CASE, citing("Invoice.java"), false)).isFalse();
    }

    private static Finding citing(String path) {
        return new Finding("Rent.java", 3, Severity.HIGH, "It is wrong.", List.of(new Evidence(Side.HEAD, path, 1, 2)));
    }
}
