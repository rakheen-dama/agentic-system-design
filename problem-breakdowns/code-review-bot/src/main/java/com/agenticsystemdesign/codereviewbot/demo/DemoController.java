package com.agenticsystemdesign.codereviewbot.demo;

import com.agenticsystemdesign.codereviewbot.github.FakeGitHub;
import com.agenticsystemdesign.codereviewbot.github.GitHub;
import com.agenticsystemdesign.codereviewbot.github.MarrowLane;
import com.agenticsystemdesign.codereviewbot.intake.WebhookSignature;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords;
import com.agenticsystemdesign.codereviewbot.snapshot.GitRepositories;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** What people and GitHub do in the demo, and what the page at {@code /} shows. Not part of the bot. */
@RestController
@RequestMapping("/demo")
class DemoController {

    record Comment(String login, String text, String delivery) { }

    private static final String REPO = MarrowLane.REPO;

    private final FakeGitHub github;
    private final GitRepositories git;
    private final ReviewRecords reviews;
    private final WebhookSignature signature;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final RestClient self;
    private final Environment environment;

    DemoController(FakeGitHub github, GitRepositories git, ReviewRecords reviews, WebhookSignature signature,
                   JdbcClient jdbc, JsonMapper json, RestClient.Builder http, Environment environment) {
        this.github = github;
        this.git = git;
        this.reviews = reviews;
        this.signature = signature;
        this.jdbc = jdbc;
        this.json = json;
        this.self = http.build();
        this.environment = environment;
    }

    @GetMapping("/pulls")
    List<Map<String, Object>> pulls() {
        return jdbc.sql("select number, title, author from github.pulls where repo = :r order by number")
                .param("r", REPO).query().listOfRows();
    }

    /** The pull request as GitHub shows it, and what the bot kept to itself. */
    @GetMapping("/pulls/{number}")
    Map<String, Object> pull(@PathVariable int number) {
        GitHub.Pull pull = github.pull(REPO, number);
        try (var snapshot = git.pin(REPO, pull.baseSha(), pull.headSha())) {
            return Map.of("pull", pull,
                    "files", snapshot.changes().stream().map(f -> Map.of("path", f.path(), "patch", f.patch())).toList(),
                    "posted", github.reviews(REPO, number).stream()
                            .map(r -> Map.of("review", r, "comments", github.comments(r.id()))).toList(),
                    "reviews", jdbc.sql("""
                                    select id, mode, version, status, outcome, cut_short,
                                           (select sum(spent_usd) from budgets b where b.review_id = r.id) as usd,
                                           (select count(*) from model_calls m where m.review_id = r.id) as calls,
                                           round(extract(epoch from coalesce(finished_at, now()) - created_at)) as seconds
                                    from reviews r where pr_number = :n and mode <> 'EVAL' order by created_at desc""")
                            .param("n", number).query().listOfRows());
        }
    }

    /** One review's inside: every tool call, and every finding with its verdict. */
    @GetMapping("/reviews/{id}")
    Map<String, Object> review(@PathVariable String id) {
        return Map.of("findings", reviews.checked(id), "tools", jdbc.sql("""
                        select t.author, t.seq / 100 as step, c ->> 'name' as tool, c ->> 'arguments' as arguments
                        from turns t, jsonb_array_elements(t.body -> 'toolCalls') c
                        where t.review_id = :i and t.kind = 'ASSISTANT' order by t.created_at, t.author, t.seq""")
                .param("i", id).query().listOfRows(), "experiments", jdbc.sql("""
                        select finding_seq, step, code, base_result, head_result, base_output, head_output, reproduced
                        from experiments where review_id = :i order by finding_seq, step""")
                .param("i", id).query().listOfRows());
    }

    /** Someone comments; GitHub signs the event and delivers it to the bot's webhook over HTTP. */
    @PostMapping(path = "/pulls/{number}/comments", consumes = "application/json")
    ResponseEntity<String> comment(@PathVariable int number, @RequestBody Comment comment) {
        byte[] event = json.writeValueAsBytes(Map.of("action", "created",
                "issue", Map.of("number", number, "pull_request", Map.of()),
                "repository", Map.of("full_name", REPO),
                "comment", Map.of("user", Map.of("login", comment.login()), "body", comment.text())));
        ResponseEntity<String> answer = self.post().uri("http://127.0.0.1:" + environment.getRequiredProperty("local.server.port")
                        + "/webhooks/github").contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", "issue_comment").header(WebhookSignature.HEADER, signature.sign(event))
                .header("X-GitHub-Delivery", comment.delivery() == null ? UUID.randomUUID().toString()
                        : comment.delivery())
                .body(event).retrieve().toEntity(String.class);
        // the status and the body only: the inner response's own headers (its chunking) aren't ours to repeat
        return ResponseEntity.status(answer.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                .body(answer.getBody());
    }

    /** The author pushes one more commit. */
    @PostMapping(path = "/pulls/{number}/push", consumes = "application/json")
    Map<String, String> push(@PathVariable int number) {
        GitHub.Pull pull = github.pull(REPO, number);
        try (var snapshot = git.pin(REPO, pull.baseSha(), pull.headSha())) {
            Map<String, String> files = new TreeMap<>(snapshot.files(Side.HEAD));
            files.merge("NOTES.md", "One more thing.\n", String::concat);
            String head = git.commit(REPO, pull.headSha(), "One more thing", files);
            github.push(REPO, number, head);
            return Map.of("head", head);
        }
    }

    /** GitHub will take the next review and lose its answer. */
    @PostMapping(path = "/github/lose-next-answer", consumes = "application/json")
    void loseNextAnswer() {
        github.loseNextAnswer();
    }
}
