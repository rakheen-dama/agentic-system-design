package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.grade.Rubric;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /evals/judge/calibrate?rubric=&split=}: measures the configured judge (optionally with another
 * rubric) against the human labels of one split, and says whether each check is now trusted.
 * {@code GET /evals/judge/calibrations}: every measurement, per judge version.
 */
@RestController
class CalibrationController {

    private final Judge judge;
    private final Calibration calibration;
    private final JudgeTrust trust;

    CalibrationController(Judge judge, Calibration calibration, JudgeTrust trust) {
        this.judge = judge;
        this.calibration = calibration;
        this.trust = trust;
    }

    record Result(JudgeVersionView judge, Calibration.Report report, Map<String, JudgeTrust.Assessment> trust) { }

    /** The judge version without its rubric text (the id hashes it). */
    record JudgeVersionView(String id, String model, String rubricId, double temperature, int votes) { }

    @PostMapping("/evals/judge/calibrate")
    Result calibrate(@RequestParam(required = false) String rubric,
                     @RequestParam(defaultValue = "VALIDATION") CalibrationItem.Split split) {
        JudgeVersion version = rubric == null || rubric.isBlank()
                ? judge.current() : Rubric.load(rubric).judgeWith(judge.current());
        Calibration.Report report = calibration.measure(version, split);
        Map<String, JudgeTrust.Assessment> assessments = new LinkedHashMap<>();
        report.checks().forEach(a -> assessments.put(a.check(), trust.assess(version.id(), a.check())));
        return new Result(new JudgeVersionView(version.id(), version.model().toString(), version.rubricId(),
                version.temperature(), version.votes()), report, assessments);
    }

    @GetMapping("/evals/judge/calibrations")
    Map<String, List<Calibration.Row>> calibrations() {
        return calibration.rows();
    }

    @ExceptionHandler({IllegalArgumentException.class, UncheckedIOException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRubric(RuntimeException e) {
        return Map.of("error", e.getMessage());
    }
}
