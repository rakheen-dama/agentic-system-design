package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Questions and their keys, from {@code src/test/resources/<name>.yaml}. {@code tuning.yaml} shows the format;
 * {@code held-out.yaml} is written by somebody who has seen neither the prompts nor the plan, and is used once.
 */
record ExamSet(String name, List<Question> questions) {

    private static final Pattern PICKS = Pattern.compile("\\b(LIMIT|FETCH|TOP|OFFSET|QUALIFY|ROWNUM|ANY_VALUE|FIRST_VALUE|"
            + "LAST_VALUE|NTH_VALUE|MODE|DISTINCT\\s+ON)\\b");
    private static final Pattern FIRST = Pattern.compile("(=|<=)\\s*1\\b|<\\s*2\\b");

    /** @param heldOut how many of them the held-out set has */
    enum Kind {
        ONE_FILTER("One filter or one table", 6), WEEKS("Several weeks", 4), STEPS("Step by step", 5),
        NONE("The answer is \"none\"", 4), NOT_THERE("Not in the data", 5);

        final String title;
        final int heldOut;

        Kind(String title, int heldOut) {
            this.title = title;
            this.heldOut = heldOut;
        }
    }

    /**
     * The key is there twice: worked out by a Python script, and by the SQL beside it, which runs whenever the file is read.
     *
     * @param march       the right answer, a line for each customer, box or value; none if nobody is
     * @param secondMarch the same for the second month
     * @param sql         its rows, with " | " between columns, are the key too, in any order
     * @param missing     for NOT_THERE, in place of the other three: what the data lacks
     */
    record Question(String id, Kind kind, String question, List<String> march, List<String> secondMarch, String sql,
                    String missing) {

        String rightAnswer(int month) {
            if (kind == Kind.NOT_THERE) {
                return "The data can't tell: " + missing;
            }
            List<String> key = month == 1 ? march : secondMarch;
            return key.isEmpty() ? "None" : String.join("\n", key);
        }
    }

    /**
     * @param march       over the rows of the month that is asked about
     * @param secondMarch over the other month's
     * @throws IllegalArgumentException with everything that is wrong in the file
     */
    static ExamSet read(String name, QueryTool march, QueryTool secondMarch) throws IOException {
        try (InputStream in = ExamSet.class.getResourceAsStream("/" + name + ".yaml")) {
            if (in == null) {
                throw new IllegalStateException("There is no exam: src/test/resources/" + name + ".yaml isn't there");
            }
            return parse(name, new String(in.readAllBytes(), StandardCharsets.UTF_8), march, secondMarch);
        }
    }

    static ExamSet parse(String name, String yaml, QueryTool march, QueryTool secondMarch) {
        YAMLMapper mapper = YAMLMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        ExamSet set = new ExamSet(name, List.of(mapper.readValue(yaml, Question[].class)));
        List<String> wrong = new ArrayList<>();
        set.questions.forEach(one -> check(one, march, secondMarch, wrong));
        if (set.questions.stream().map(Question::id).distinct().count() < set.questions.size()) {
            wrong.add("two questions have the same id");
        }
        for (Kind kind : name.equals("held-out") ? Kind.values() : new Kind[0]) {
            long there = set.questions.stream().filter(one -> one.kind == kind).count();
            if (there != kind.heldOut) {
                wrong.add(there + " of " + kind.heldOut + " questions of the kind " + kind);
            }
        }
        if (!wrong.isEmpty()) {
            throw new IllegalArgumentException("mistakes in " + name + ":\n" + String.join("\n", wrong));
        }
        return set;
    }

    private static void check(Question one, QueryTool march, QueryTool secondMarch, List<String> wrong) {
        if (one.id == null || one.kind == null || one.question == null || one.question.isBlank()) {
            wrong.add(one.id + ": id, kind and question have to be there");
        } else if (one.kind == Kind.NOT_THERE) {
            if (one.missing == null || one.march != null || one.secondMarch != null || one.sql != null) {
                wrong.add(one.id + ": what isn't in the data has \"missing\", and no other key");
            }
        } else if (one.missing != null || one.march == null || one.secondMarch == null || one.sql == null) {
            wrong.add(one.id + ": march, secondMarch and sql have to be there, and no \"missing\"");
        } else {
            if ((one.kind == Kind.NONE) != one.march.isEmpty() || one.kind == Kind.NONE && one.secondMarch.isEmpty()) {
                wrong.add(one.id + ": only a question of the kind NONE has nobody in March, and it has somebody in the second");
            }
            if (picks(one)) {
                wrong.add(one.id + ": its SQL picks some rows out of others, and a tie would go unseen. Compare with a MIN or a "
                        + "MAX, or take RANK() = 1");
            }
            compare(one, one.march, march, "March", wrong);
            compare(one, one.secondMarch, secondMarch, "the second March", wrong);
        }
    }

    /** Two boxes can both be the latest. A key that takes the first row names one, and calls the other a mistake. */
    private static boolean picks(Question one) {
        String sql = one.sql.replaceAll("'[^']*'", "''").toUpperCase(Locale.ROOT);
        return PICKS.matcher(sql).find() || sql.contains("ROW_NUMBER") && FIRST.matcher(sql).find();
    }

    private static void compare(Question one, List<String> key, QueryTool rows, String month, List<String> wrong) {
        try {
            List<String> all = rows.query(one.sql).lines().toList();
            if (all.getLast().endsWith(" shown")) {
                wrong.add("%s, %s: its SQL has %s, and nobody can compare all".formatted(one.id, month, all.getLast()));
                return;
            }
            List<String> found = all.size() == 1 ? List.of() : all.subList(1, all.size() - 1); // without head and count
            if (!found.stream().sorted().toList().equals(key.stream().sorted().toList())) {
                wrong.add("%s, %s: the key says %s, and its SQL %s".formatted(one.id, month, key, found));
            }
        } catch (QueryTool.NoRows e) {
            wrong.add("%s, %s: its SQL doesn't run: %s".formatted(one.id, month, e.getMessage()));
        }
    }

    Map<String, Question> byId() {
        return questions.stream().collect(Collectors.toMap(Question::id, one -> one));
    }

    /** Changes with everything in the file but its comments. */
    String hash() {
        return UUID.nameUUIDFromBytes(questions.toString().getBytes(StandardCharsets.UTF_8)).toString().substring(0, 13);
    }
}
