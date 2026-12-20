package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.vote.Question;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The contract and the question the module works on. The README's results belong to exactly these words. */
public final class Fixtures {

    private Fixtures() { }

    public static String contractText() {
        return read("contract/fulfilment-agreement.md");
    }

    public static Question question(Contract contract, JsonMapper json) {
        JsonNode question = json.readTree(read("contract/vote-question.json"));
        return new Question(contract.section(question.path("section").asString()).text(),
                question.path("question").asString(), question.path("expected").asString());
    }

    private static String read(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
