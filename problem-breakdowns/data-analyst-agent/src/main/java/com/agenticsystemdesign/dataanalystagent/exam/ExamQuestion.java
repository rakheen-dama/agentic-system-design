package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * @param expect every number that a right answer holds; empty unless the kind is FIGURE or ONE_OFF
 * @param key    the meaning that a careful person would pick, for FIGURE and NOTHING; else null
 */
public record ExamQuestion(String id, Kind kind, String question, List<BigDecimal> expect, Key key) {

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

    /** Without a place or a film: null. */
    public record Key(String figure, String place, String film, Split split, LocalDate from, LocalDate to) {

        boolean is(Meaning meaning) {
            return meaning.figure().name().equals(figure) && meaning.split() == split
                    && meaning.place().named().equals(Optional.ofNullable(place))
                    && meaning.film().equals(Optional.ofNullable(film))
                    && meaning.period().equals(new Period(from, to));
        }
    }

    public ExamQuestion {
        expect = expect == null ? List.of() : List.copyOf(expect);
    }

    /** {@code tuning.yaml}: the prompts and the agreed sentences were written with these in view. */
    public static List<ExamQuestion> tuning() {
        try (InputStream in = ExamQuestion.class.getResourceAsStream("/tuning.yaml")) {
            return List.of(YAMLMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                    .readValue(in, ExamQuestion[].class));
        } catch (IOException e) {
            throw new UncheckedIOException("can't read tuning.yaml", e);
        }
    }
}
