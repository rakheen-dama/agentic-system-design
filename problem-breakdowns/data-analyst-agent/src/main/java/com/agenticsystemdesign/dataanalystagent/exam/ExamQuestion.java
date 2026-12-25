package com.agenticsystemdesign.dataanalystagent.exam;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** @param expect every number that a right answer holds; empty unless the kind is FIGURE or ONE_OFF */
public record ExamQuestion(String id, Kind kind, String question, List<BigDecimal> expect) {

    public enum Kind {
        /** One of the agreed figures answers it. */
        FIGURE,
        /** The data answers it, and no agreed figure does. */
        ONE_OFF,
        /** It can mean two things, or leaves something out: the right answer is a question. */
        UNCLEAR,
        /** The data doesn't have it: the right answer is a no, or a question. */
        NOT_HERE,
        /** The right answer is 0. */
        NOTHING
    }

    public ExamQuestion {
        expect = expect == null ? List.of() : List.copyOf(expect);
    }

    /** {@code tuning.yaml}: the prompts and word lists were written with these in view, so they flatter the desk. */
    public static List<ExamQuestion> tuning() {
        try (InputStream in = ExamQuestion.class.getResourceAsStream("/tuning.yaml")) {
            return List.of(YAMLMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                    .readValue(in, ExamQuestion[].class));
        } catch (IOException e) {
            throw new UncheckedIOException("can't read tuning.yaml", e);
        }
    }
}
