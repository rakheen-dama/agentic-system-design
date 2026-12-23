package com.agenticsystemdesign.codereviewbot.feedback;

import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LearningController {

    record Feedback(String reviewId, int finding, String login, Learning.Says says, String note) { }

    record Audit(String reviewId, String by, String missedIn, List<String> showsIn, String note) { }

    record Decision(boolean approve, String by) { }

    private final Learning learning;
    private final JdbcClient jdbc;

    LearningController(Learning learning, JdbcClient jdbc) {
        this.learning = learning;
        this.jdbc = jdbc;
    }

    @PostMapping(path = "/feedback", consumes = "application/json")
    void feedback(@RequestBody Feedback f) {
        learning.feedback(f.reviewId(), f.finding(), f.login(), f.says(), f.note());
    }

    @GetMapping("/audits/sample")
    List<Learning.ToAudit> sample(@RequestParam(defaultValue = "3") int count) {
        return learning.sample(count);
    }

    @PostMapping(path = "/audits", consumes = "application/json")
    void audit(@RequestBody Audit a) {
        learning.audit(a.reviewId(), a.by(), a.missedIn(), a.showsIn() == null ? List.of() : a.showsIn(), a.note());
    }

    @GetMapping("/candidates")
    List<Learning.Candidate> candidates() {
        return learning.candidates();
    }

    @PostMapping(path = "/candidates/{id}", consumes = "application/json")
    void decide(@PathVariable long id, @RequestBody Decision d) {
        learning.decide(id, d.approve(), d.by());
    }

    /** A rule of the database said no: feedback on something never posted, or approving one's own report. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    void refused() { }

    /** What the version under trial would have done, beside what was posted. */
    @GetMapping("/shadow")
    List<Map<String, Object>> shadow() {
        return jdbc.sql("""
                        select l.id as review, l.version, l.outcome, s.version as shadow_version,
                               s.outcome as shadow_outcome,
                               (select count(*) from verdicts v where v.review_id = l.id and v.verdict = 'SUPPORTED') as findings,
                               (select count(*) from verdicts v where v.review_id = s.id and v.verdict = 'SUPPORTED') as shadow_findings,
                               (select sum(spent_usd) from budgets b where b.review_id = l.id) as usd,
                               (select sum(spent_usd) from budgets b where b.review_id = s.id) as shadow_usd
                        from reviews s join reviews l on l.id = replace(s.id, '-shadow', '')
                        where s.mode = 'SHADOW' order by s.created_at""").query().listOfRows();
    }
}
