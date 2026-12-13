package com.agenticsystemdesign.rag.evals;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The eval set: questions engineers ask, each with the evidence its answer needs. */
public final class EvalSet {

    private EvalSet() { }

    public static List<EvalQuestion> load() {
        try (InputStream in = new ClassPathResource("evals/questions.yaml").getInputStream()) {
            return YAMLMapper.builder().build().readValue(in, new TypeReference<List<EvalQuestion>>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
