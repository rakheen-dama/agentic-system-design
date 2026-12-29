package com.agenticsystemdesign.codeexecution.tools;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * One thing that can be asked of the two systems. The text for the model, the Python function and the check of the
 * arguments are all made from this.
 *
 * @param returns the Python type of the result
 * @param work    only reads; its arguments have been checked
 */
public record Tool(String name, List<Parameter> parameters, String returns, String description,
                   Function<Map<String, String>, Object> work) {

    public record Parameter(String name, Format format) { }

    /** Every argument is a text of one of these forms. */
    public enum Format {
        DAY("YYYY-MM-DD, such as 2027-03-02", "\\d{4}-\\d\\d-\\d\\d"),
        CUSTOMER("an id such as C-214", "C-\\d{3}");

        final String words;
        private final String pattern;

        Format(String words, String pattern) {
            this.words = words;
            this.pattern = pattern;
        }

        boolean fits(String text) {
            return text.matches(pattern) && (this != DAY || isADay(text));
        }

        private static boolean isADay(String text) {
            try {
                LocalDate.parse(text);
                return true;
            } catch (DateTimeParseException e) { // 30 February
                return false;
            }
        }
    }

    public Tool {
        if (!name.matches("[a-z_]+") || parameters.stream().anyMatch(p -> !p.name().matches("[a-z_]+"))) {
            throw new IllegalArgumentException("a tool's name and its parameters become Python names: " + name);
        }
    }
}
