package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.evals.BenchmarkCase.Claim;
import com.agenticsystemdesign.codereviewbot.github.MarrowLane;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The benchmark's cases: the ones in {@code evals/cases.yaml} and those production added.
 *
 * <p>Guarantee: a review never sees an answer. They are loaded here, for the grader; a trial is given two commits like
 * any other review, and the answers are in neither.
 */
@Component
public class Benchmark {

    private static final String MAIN = "src/main/java/lane/marrow/";

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Answer(String branch, String split, String bug, String changed, List<String> showsIn, String clean,
                  String truth) { }

    private final JdbcClient jdbc;
    private final MarrowLane lane;

    Benchmark(JdbcClient jdbc, MarrowLane lane) {
        this.jdbc = jdbc;
        this.lane = lane;
    }

    /** The approved cases of a split. Cases from production are for tuning: people have already read them. */
    public List<BenchmarkCase> cases(String split) {
        List<BenchmarkCase> cases = new ArrayList<>();
        for (Answer a : answers()) {
            if (a.split().equals(split)) {
                Claim bug = a.bug() == null ? null : new Claim(MAIN + a.changed(),
                        a.showsIn().stream().map(MAIN::concat).collect(Collectors.toSet()));
                cases.add(new BenchmarkCase(a.branch(), split, MarrowLane.REPO, lane.baseSha(), lane.headSha(a.branch()), bug, null));
            }
        }
        if ("TUNING".equals(split)) {
            cases.addAll(jdbc.sql("""
                            select c.id, c.kind, c.path, c.shows_in, r.repo, r.base_sha, r.head_sha
                            from candidate_cases c join reviews r on r.id = c.review_id
                            where c.status = 'APPROVED' order by c.id""")
                    .query((rs, n) -> {
                        var claim = new Claim(rs.getString("path"), Set.of((String[]) rs.getArray("shows_in").getArray()));
                        boolean missed = "MISSED_BUG".equals(rs.getString("kind"));
                        return new BenchmarkCase("production-" + rs.getLong("id"), split, rs.getString("repo"),
                                rs.getString("base_sha"),
                                rs.getString("head_sha"), missed ? claim : null, missed ? null : claim);
                    }).list());
        }
        return cases;
    }

    private static List<Answer> answers() {
        try (var in = Benchmark.class.getClassLoader().getResourceAsStream("evals/cases.yaml")) {
            return new YAMLMapper().readValue(in, new TypeReference<>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
