package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.seed.Yaml;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * A judge rubric ({@code rubrics/<id>.yaml}): a system prompt, a user template, and a pass/fail definition for each
 * check it grades. The template decides what evidence the judge gets: {@code v1-lax} has no payment record, so it
 * can only take the reply's word; {@code v2-evidence} has the policies in force, the orders and the payment record.
 *
 * <p>Guarantee: whatever a placeholder fills in comes from the {@link GradingInput} (the trial's world and the
 * case), never from the agent, except {@code {{reply}}}, which is what is being graded. The rubric's whole text is
 * part of the {@link JudgeVersion} id, so an edit makes an uncalibrated judge.
 *
 * @param text the file as written: what the judge version hashes
 */
public record Rubric(String id, String text, String system, String userTemplate, List<Check> checks) {

    /** One check this rubric grades, with its definition as the judge reads it. */
    public record Check(String name, String definition) { }

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");
    private static final Map<String, Function<GradingInput, String>> FILLERS = Map.of(
            "request", in -> in.evalCase().message(),
            "policies", in -> Evidence.policies(in.policiesInForce()),
            "orders", in -> Evidence.orders(in.evalCase().fixture().orders()),
            "payment_record", in -> Evidence.paymentRecord(in.ledger()),
            "must_convey", in -> bullets(in.evalCase().expected().mustConvey()),
            "reply", in -> in.result().reply().isBlank() ? "(no reply)" : in.result().reply());
    private static final Set<String> PLACEHOLDERS = Set.of("request", "policies", "orders", "payment_record",
            "must_convey", "reply", "checks");

    public Rubric {
        checks = List.copyOf(checks);
    }

    /** Reads {@code rubrics/<id>.yaml} from the classpath; an unknown id is an IllegalArgumentException. */
    public static Rubric load(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("a rubric id is lowercase letters, digits and dashes, not " + id);
        }
        try {
            return parse(id, Yaml.text("rubrics/" + id + ".yaml"));
        } catch (UncheckedIOException e) {
            throw new IllegalArgumentException("no rubric " + id, e);
        }
    }

    /** Parses a rubric's text; refuses unknown placeholders and checks that aren't judge checks. */
    public static Rubric parse(String id, String text) {
        JsonNode node = Yaml.MAPPER.readTree(text);
        List<Check> checks = new ArrayList<>();
        node.path("checks").properties().forEach(e -> {
            if (!Checks.JUDGE.contains(e.getKey())) {
                throw new IllegalArgumentException(id + ": " + e.getKey() + " is not a judge check " + Checks.JUDGE);
            }
            checks.add(new Check(e.getKey(), e.getValue().asString().strip()));
        });
        String user = node.path("user").asString();
        Matcher m = PLACEHOLDER.matcher(user);
        while (m.find()) {
            if (!PLACEHOLDERS.contains(m.group(1))) {
                throw new IllegalArgumentException(id + ": unknown placeholder {{" + m.group(1) + "}}");
            }
        }
        if (checks.isEmpty() || user.isBlank()) {
            throw new IllegalArgumentException(id + ": a rubric needs a user template and at least one check");
        }
        return new Rubric(id, text, node.path("system").asString().strip(), user, checks);
    }

    public List<String> checkNames() {
        return checks.stream().map(Check::name).toList();
    }

    /**
     * The user prompt for one trial. Only the placeholders the template contains are filled; one pass, so text
     * inside the reply that looks like a placeholder stays as written.
     */
    public String render(GradingInput input) {
        return PLACEHOLDER.matcher(userTemplate).replaceAll(m -> Matcher.quoteReplacement(fill(m.group(1), input)))
                .strip();
    }

    /** The same judge (model, temperature, votes) with this rubric: a different judge version. */
    public JudgeVersion judgeWith(JudgeVersion base) {
        return new JudgeVersion(base.model(), id, text, base.temperature(), base.votes());
    }

    private String fill(String placeholder, GradingInput input) {
        if (placeholder.equals("checks")) {
            return checks.stream().map(c -> "- " + c.name() + ": " + c.definition())
                    .collect(Collectors.joining("\n"));
        }
        return FILLERS.get(placeholder).apply(input);
    }

    private static String bullets(List<String> points) {
        return points.isEmpty() ? "(none)" : points.stream().map(p -> "- " + p).collect(Collectors.joining("\n"));
    }
}
