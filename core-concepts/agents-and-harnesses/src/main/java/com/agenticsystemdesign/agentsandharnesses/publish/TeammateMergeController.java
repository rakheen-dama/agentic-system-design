package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo only: a teammate merges into the destination while a proposal waits, so its approved base is no longer the
 * head. Publishing then finds BASE_MOVED, and the run rebases, re-verifies and asks again.
 * <ul>
 *   <li>{@code touch=unrelated} (default) edits a comment in {@code Invoice.java}: the agent's edits replay cleanly.</li>
 *   <li>{@code touch=same-text} renames the discount table the fix for ISSUE-101 edits: the replay conflicts.</li>
 * </ul>
 * Behaviour is unchanged by both, so the verifier's hidden regression cases still pass on the new base. It exists
 * only when {@code agent.demo-endpoints} is on (demo.sh turns it on; off by default), and only a maintainer may
 * call it: it moves the destination branch.
 */
@RestController
@ConditionalOnBooleanProperty("agent.demo-endpoints")
public class TeammateMergeController {

    /** One find-and-replace on one file. */
    record Change(String path, String find, String replace) { }

    private static final Map<String, List<Change>> MERGES = Map.of(
            "unrelated", List.of(new Change("src/shop/Invoice.java",
                    "/** The invoice summary emailed to business customers. */",
                    "/** The invoice summary emailed to business customers (wording agreed with finance). */")),
            // Every line a fix for the negative total is likely to edit: the table and the lookup.
            "same-text", List.of(
                    new Change("src/shop/DiscountPolicy.java", "PERCENT_OFF", "PERCENT_BY_CODE"),
                    new Change("src/shop/DiscountPolicy.java", "\"SAVE10\", new BigDecimal(\"10\")",
                            "\"SAVE10\", BigDecimal.TEN"),
                    new Change("src/shop/DiscountPolicy.java", "\"SAVE25\", new BigDecimal(\"25\")",
                            "\"SAVE25\", new BigDecimal(\"25.0\")")));

    private final LocalCodeHost codeHost;
    private final Identity identity;
    private final String destination;

    public TeammateMergeController(LocalCodeHost codeHost, Identity identity, AgentProperties properties) {
        this.codeHost = codeHost;
        this.identity = identity;
        this.destination = properties.approval().destination();
    }

    @PostMapping("/demo/code-host/merge")
    public ResponseEntity<?> merge(@RequestHeader(name = Identity.HEADER, required = false) String user,
                                   @RequestParam(defaultValue = "unrelated") String touch) {
        if (!identity.isMaintainer(user)) {
            return problem(HttpStatus.FORBIDDEN, "only a maintainer may merge as the teammate");
        }
        List<Change> changes = MERGES.get(touch);
        if (changes == null) {
            return problem(HttpStatus.BAD_REQUEST, "touch must be one of " + MERGES.keySet());
        }
        String head = codeHost.head(destination);
        var files = new TreeMap<>(codeHost.revision(head).files());
        for (Change change : changes) {
            String content = files.get(change.path());
            if (content == null || !content.contains(change.find())) {
                return problem(HttpStatus.CONFLICT, change.path() + " no longer has the text this merge changes");
            }
            files.put(change.path(), content.replace(change.find(), change.replace()));
        }
        return codeHost.commit(destination, head, files, "Teammate's merge (" + touch + ")", "teammate")
                .<ResponseEntity<?>>map(newHead -> ResponseEntity.ok(Map.of("branch", destination,
                        "previousHead", head, "head", newHead, "changed", changes.getFirst().path())))
                .orElseGet(() -> problem(HttpStatus.CONFLICT, destination + " moved during the merge; try again"));
    }

    private static ResponseEntity<?> problem(HttpStatus status, String detail) {
        return ResponseEntity.of(ProblemDetail.forStatusAndDetail(status, detail)).build();
    }
}
