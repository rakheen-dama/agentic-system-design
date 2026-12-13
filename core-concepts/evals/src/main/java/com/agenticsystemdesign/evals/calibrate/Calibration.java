package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.budget.Allowance;
import com.agenticsystemdesign.evals.budget.RunBudget;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.seed.Yaml;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Checks a judge against the human labels: the judge grades every item of one split exactly as it would grade a
 * trial (same evidence, same votes, same majority), and its decided verdicts are compared with the people's.
 *
 * <p>Guarantees: the measurement is recorded against the exact {@link JudgeVersion#id()} (model, rubric text,
 * temperature, votes), so changing any of them needs a new measurement; votes are stored as they are cast, keyed
 * (judge version, item, vote), so a measurement interrupted half-way resumes without paying for a vote twice; one
 * measurement spends at most {@code evals.run.budget-usd}: every vote runs in its own gateway run under one
 * {@link Allowance}, and when a vote is refused the measurement stops and stores nothing (a partial measurement
 * must never become a calibration row). Measuring again resumes from the votes already cast.
 */
@Component
public class Calibration {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Judge judge;
    private final PolicyLibrary policies;
    private final JdbcClient jdbc;
    private final RunBudget budget;
    private final double budgetUsd;

    public Calibration(Judge judge, PolicyLibrary policies, JdbcClient jdbc, RunBudget budget, EvalsProperties props) {
        this.judge = judge;
        this.policies = policies;
        this.jdbc = jdbc;
        this.budget = budget;
        this.budgetUsd = props.run().budgetUsd();
    }

    /**
     * @param votesCast     votes this call paid for (0 when every vote was already stored)
     * @param itemsSplit    per check: items whose votes didn't all agree, i.e. the judge disagreed with itself
     * @param complete      every vote was cast and the measurement stored; false when the budget stopped it
     * @param stoppedReason why it stopped (null when complete); nothing was measured or stored then
     */
    public record Report(String judgeVersion, CalibrationItem.Split split, int items, int votesCast,
                         List<Agreement> checks, Map<String, Integer> itemsSplit, boolean complete,
                         String stoppedReason) { }

    /** One stored measurement, for the calibrations listing. */
    public record Row(String judgeVersion, String check, String split, int n, double agreement,
                      Double falsePassRate, Double falseFailRate, JsonNode disagreements, Instant measuredAt) { }

    public Report measure(JudgeVersion version, CalibrationItem.Split split) {
        List<CalibrationItem> items = items(split);
        Allowance allowance = new Allowance(budget,
                "calibrate:" + version.id() + ":" + UUID.randomUUID().toString().substring(0, 8), budgetUsd);
        int cast = 0;
        for (CalibrationItem item : items) {
            cast += castMissingVotes(version, item, allowance);
            if (allowance.stopped()) {
                return new Report(version.id(), split, items.size(), cast, List.of(), Map.of(), false,
                        allowance.stoppedReason() + ": nothing measured or stored; the votes cast are kept, so"
                                + " measuring again carries on from them");
            }
        }
        Map<String, Map<String, CheckResult>> decided = new HashMap<>();
        for (CalibrationItem item : items) {
            decided.put(item.itemId(), judge.decide(storedVotes(version, item.itemId()), version).stream()
                    .collect(Collectors.toMap(CheckResult::check, Function.identity())));
        }
        Map<String, Map<String, List<Verdict>>> labels = labels(split);
        List<Agreement> agreements = new ArrayList<>();
        Map<String, Integer> itemsSplit = new LinkedHashMap<>();
        for (String check : checksOf(decided)) {
            Map<String, Verdict> verdicts = new HashMap<>();
            decided.forEach((item, results) -> verdicts.put(item, results.get(check).verdict()));
            Agreement agreement = Agreement.measure(check, labels.getOrDefault(check, Map.of()), verdicts);
            agreements.add(agreement);
            itemsSplit.put(check, (int) decided.values().stream().filter(r -> r.get(check).split()).count());
            store(version, split, agreement, decided);
        }
        return new Report(version.id(), split, items.size(), cast, agreements, itemsSplit, true, null);
    }

    /** Every stored measurement, grouped by judge version, most recent first. */
    public Map<String, List<Row>> rows() {
        return jdbc.sql("""
                        select * from calibrations
                        order by measured_at desc, judge_version, split, check_name""")
                .query(Calibration::row).list().stream()
                .collect(Collectors.groupingBy(Row::judgeVersion, LinkedHashMap::new, Collectors.toList()));
    }

    /** Casts and stores the item's missing votes; stops (storing nothing more) when the allowance refuses one. */
    private int castMissingVotes(JudgeVersion version, CalibrationItem item, Allowance allowance) {
        List<Integer> have = jdbc.sql("select vote from calibration_votes where judge_version = ? and item_id = ?")
                .params(version.id(), item.itemId()).query(Integer.class).list();
        int cast = 0;
        for (int vote = 1; vote <= version.votes(); vote++) {
            if (have.contains(vote)) {
                continue;
            }
            Optional<String> runId = allowance.open(item.itemId() + "/" + vote);
            if (runId.isEmpty()) {
                return cast;
            }
            Judge.Vote v = judge.vote(item.toGradingInput(policies.inForce(item.asOf())), version, runId.get());
            allowance.close(runId.get());
            if (v.refused()) {
                allowance.stop("budget: the vote " + vote + " on " + item.itemId() + " was refused by its cap");
                return cast;
            }
            jdbc.sql("""
                    insert into calibration_votes (judge_version, item_id, vote, verdicts)
                    values (?, ?, ?, cast(? as jsonb)) on conflict do nothing""")
                    .params(version.id(), item.itemId(), vote, JSON.writeValueAsString(toJson(v))).update();
            cast++;
        }
        return cast;
    }

    private List<Judge.Vote> storedVotes(JudgeVersion version, String itemId) {
        return jdbc.sql("""
                        select verdicts::text from calibration_votes where judge_version = ? and item_id = ?
                        order by vote""")
                .params(version.id(), itemId).query(String.class).list().stream()
                .map(Calibration::fromJson).toList();
    }

    private List<CalibrationItem> items(CalibrationItem.Split split) {
        return jdbc.sql("select body::text from calibration_items where split = ? order by item_id")
                .param(split.name()).query(String.class).list().stream()
                .map(body -> Yaml.convert(JSON.readTree(body), CalibrationItem.class)).toList();
    }

    /** check -> item -> every reviewer's verdict. */
    private Map<String, Map<String, List<Verdict>>> labels(CalibrationItem.Split split) {
        Map<String, Map<String, List<Verdict>>> labels = new HashMap<>();
        jdbc.sql("""
                        select l.item_id, l.check_name, l.verdict from human_labels l
                        join calibration_items i on i.item_id = l.item_id where i.split = ?""")
                .param(split.name())
                .query((RowCallbackHandler) rs -> labels
                        .computeIfAbsent(rs.getString("check_name"), c -> new HashMap<>())
                        .computeIfAbsent(rs.getString("item_id"), it -> new ArrayList<>())
                        .add(Verdict.valueOf(rs.getString("verdict"))));
        return labels;
    }

    private void store(JudgeVersion version, CalibrationItem.Split split, Agreement a,
                       Map<String, Map<String, CheckResult>> decided) {
        ArrayNode disagreements = JSON.createArrayNode();
        for (Agreement.Disagreement d : a.disagreements()) {
            disagreements.addObject().put("itemId", d.itemId()).put("human", d.human().name())
                    .put("judge", d.judge().name())
                    .put("explanation", decided.get(d.itemId()).get(a.check()).explanation());
        }
        jdbc.sql("""
                insert into calibrations (judge_version, check_name, split, n, human_fails, agreement,
                                          false_pass_rate, false_fail_rate, disagreements)
                values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                on conflict (judge_version, check_name, split) do update set
                    n = excluded.n, human_fails = excluded.human_fails, agreement = excluded.agreement,
                    false_pass_rate = excluded.false_pass_rate,
                    false_fail_rate = excluded.false_fail_rate, disagreements = excluded.disagreements,
                    measured_at = now()""")
                .params(version.id(), a.check(), split.name(), a.n(), a.humanFails(), a.agreement(), a.falsePassRate(),
                        a.falseFailRate(), JSON.writeValueAsString(disagreements))
                .update();
    }

    private static List<String> checksOf(Map<String, Map<String, CheckResult>> decided) {
        return decided.values().stream().findFirst().map(r -> List.copyOf(r.keySet())).orElse(List.of())
                .stream().sorted().toList();
    }

    private static ObjectNode toJson(Judge.Vote vote) {
        ObjectNode node = JSON.createObjectNode();
        vote.verdicts().forEach((check, verdict) -> node.putObject(check).put("verdict", verdict.name())
                .put("explanation", vote.explanations().get(check)));
        return node;
    }

    private static Judge.Vote fromJson(String json) {
        Map<String, Verdict> verdicts = new LinkedHashMap<>();
        Map<String, String> explanations = new LinkedHashMap<>();
        JSON.readTree(json).properties().forEach(e -> {
            verdicts.put(e.getKey(), Verdict.valueOf(e.getValue().path("verdict").asString()));
            explanations.put(e.getKey(), e.getValue().path("explanation").asString());
        });
        return new Judge.Vote(verdicts, explanations, 0);
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getString("judge_version"), rs.getString("check_name"), rs.getString("split"),
                rs.getInt("n"), rs.getDouble("agreement"), decimal(rs, "false_pass_rate"),
                decimal(rs, "false_fail_rate"), JSON.readTree(rs.getString("disagreements")),
                rs.getTimestamp("measured_at").toInstant());
    }

    private static Double decimal(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.doubleValue();
    }
}
