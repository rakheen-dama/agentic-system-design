package com.agenticsystemdesign.parallelization.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.parallelization.gateway.Message;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.review.Contract.Section;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SectionSplitterTest {

    @Test
    void everyLineOfTheContractBelongsToExactlyOneSection() {
        String text = Fixtures.contractText();
        Contract contract = SectionSplitter.split(text);

        assertThat(contract.sectionIds())
                .containsExactly("fees", "service-levels", "data-protection", "liability", "termination");
        String sections = contract.sections().stream().map(Section::markdown).collect(Collectors.joining("\n\n"));
        assertThat(contract.preamble() + "\n\n" + sections + "\n").as("put back together").isEqualTo(text);

        SectionReviewer reviewer = new SectionReviewer(JsonMapper.builder().build());
        for (Section mine : contract.sections()) {
            ModelRequest request = reviewer.request(contract.preamble(), mine);
            String prompt = request.messages().stream().map(Message::content).collect(Collectors.joining("\n"));
            assertThat(prompt).as("the branch for " + mine.id()).contains(contract.preamble(), mine.markdown());
            for (Section other : contract.sections()) {
                if (other != mine) {
                    assertThat(prompt).as("the branch for " + mine.id()).doesNotContain(other.text().lines().toList());
                }
            }
            assertThat(request.temperature()).as("at 0.3 the model missed planted problems").isZero();
            assertThat(request.responseSchema().findValue("clause").path("enum").valueStream()
                    .map(JsonNode::asString)).as("the clauses a finding may name")
                    .containsExactlyElementsOf(mine.clauses());
        }

        // Two branches with one id, or a branch with nothing to read, would be a hole in the plan itself.
        for (String unplannable : new String[] {"No headings.", "## Fees\n\n## Term\n\n2.1 Two years.",
                "## Fees\n\n1.1 Ten.\n\n## Fees\n\n2.1 Twenty."}) {
            assertThatIllegalArgumentException().isThrownBy(() -> SectionSplitter.split(unplannable));
        }
    }
}
