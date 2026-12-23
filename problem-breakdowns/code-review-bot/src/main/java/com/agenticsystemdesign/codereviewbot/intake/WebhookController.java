package com.agenticsystemdesign.codereviewbot.intake;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.github.GitHub;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /webhooks/github}: a comment on a pull request that mentions the bot asks for a review. Anything else is
 * answered 200 and ignored. GitHub waits at most 10 seconds, so the review itself runs later.
 */
@RestController
class WebhookController {

    private final WebhookSignature signature;
    private final ReviewRequests requests;
    private final GitHub github;
    private final JsonMapper json;
    private final String bot;
    private final Pattern mention;

    WebhookController(WebhookSignature signature, ReviewRequests requests, GitHub github, JsonMapper json,
                      AgentProperties properties) {
        this.signature = signature;
        this.requests = requests;
        this.github = github;
        this.json = json;
        this.bot = properties.github().botLogin();
        this.mention = Pattern.compile("(?<![\\w-])@" + Pattern.quote(bot) + "(?![\\w-])", Pattern.CASE_INSENSITIVE);
    }

    @PostMapping("/webhooks/github")
    ResponseEntity<Map<String, String>> receive(
            @RequestHeader(name = WebhookSignature.HEADER, required = false) String signed,
            @RequestHeader("X-GitHub-Event") String event, @RequestHeader("X-GitHub-Delivery") String delivery,
            @RequestBody byte[] body) {
        if (!signature.matches(body, signed)) {
            return ResponseEntity.status(401).body(Map.of("error", "bad signature"));
        }
        JsonNode payload;
        try {
            payload = json.readTree(body);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "not JSON"));
        }
        String login = payload.at("/comment/user/login").asString("");
        if (!"issue_comment".equals(event) || !"created".equals(payload.path("action").asString(""))
                || !payload.at("/issue/pull_request").isObject() || bot.equals(login)
                || !mention.matcher(payload.at("/comment/body").asString("")).find()) {
            return ResponseEntity.ok(Map.of("ignored", "not a review request"));
        }
        String repo = payload.at("/repository/full_name").asString("");
        if (!Set.of("admin", "write").contains(github.permission(repo, login))) {
            return ResponseEntity.ok(Map.of("ignored", "the requester can't write to this repository"));
        }
        String review = requests.accept(delivery, repo, payload.at("/issue/number").asInt(0), login);
        return ResponseEntity.accepted().body(Map.of("review_id", review));
    }
}
