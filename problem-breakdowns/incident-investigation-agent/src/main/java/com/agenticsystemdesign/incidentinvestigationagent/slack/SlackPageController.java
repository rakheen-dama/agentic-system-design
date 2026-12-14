package com.agenticsystemdesign.incidentinvestigationagent.slack;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reads for {@code slack.html}, the fake Slack's window: channels, threads, each message with the update and the
 * evidence it cites, and one piece of evidence as saved. Read-only; the page polls it.
 */
@RestController
class SlackPageController {

    record Channel(String channel, int threads) { }

    record Thread(String ts, String text, Instant at, String investigationId, String status, String label,
                  int replies) { }

    record Cited(int seq, String headline, String source) { }

    record Post(String ts, String text, Instant at, Integer updateSeq, String kind, List<Cited> evidence) { }

    private final JdbcClient jdbc;
    private final EvidenceStore evidence;

    SlackPageController(JdbcClient jdbc, EvidenceStore evidence) {
        this.jdbc = jdbc;
        this.evidence = evidence;
    }

    @GetMapping("/slack/channels")
    List<Channel> channels() {
        return jdbc.sql("""
                        select channel, count(*) filter (where thread_ts is null) from world.slack_messages
                        group by channel order by channel""")
                .query((rs, n) -> new Channel(rs.getString(1), rs.getInt(2))).list();
    }

    /** The channel's latest threads, newest first, with the investigation each one is. */
    @GetMapping("/slack/threads")
    List<Thread> threads(@RequestParam String channel) {
        return jdbc.sql("""
                        select m.ts, m.text, m.created_at, i.id, i.status, r.label,
                               (select count(*) from world.slack_messages x where x.thread_ts = m.ts)
                        from world.slack_messages m
                        left join investigations i on i.slack_thread_ts = m.ts
                        left join reports r on r.investigation_id = i.id
                        where m.channel = :c and m.thread_ts is null order by m.ts desc limit 30""")
                .param("c", channel)
                .query((rs, n) -> new Thread(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7)))
                .list();
    }

    /** One thread, oldest first; an update's message carries its seq, kind and cited evidence. */
    @GetMapping("/slack/thread")
    List<Post> thread(@RequestParam String channel, @RequestParam String ts) {
        Map<Integer, List<Cited>> cited = jdbc.sql("""
                        select ue.update_seq, e.seq, e.headline, e.source from investigations i
                        join update_evidence ue on ue.investigation_id = i.id
                        join evidence e on e.investigation_id = ue.investigation_id and e.seq = ue.evidence_seq
                        where i.slack_thread_ts = :t order by ue.update_seq, e.seq""")
                .param("t", ts)
                .query((rs, n) -> Map.entry(rs.getInt(1), new Cited(rs.getInt(2), rs.getString(3), rs.getString(4))))
                .list().stream().collect(Collectors.groupingBy(Map.Entry::getKey,
                        Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
        return jdbc.sql("""
                        select m.ts, m.text, m.created_at, u.seq, u.kind from world.slack_messages m
                        left join updates u on u.slack_ts = m.ts
                        where m.channel = :c and (m.ts = :t or m.thread_ts = :t) order by m.ts""")
                .param("c", channel).param("t", ts)
                .query((rs, n) -> {
                    Integer seq = rs.getObject(4, Integer.class);
                    return new Post(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), seq,
                            rs.getString(5), seq == null ? List.of() : cited.getOrDefault(seq, List.of()));
                })
                .list();
    }

    /** A piece of evidence as the harness saved it (what a responder's link opens). */
    @GetMapping("/investigations/{id}/evidence/{seq}")
    Evidence evidence(@PathVariable String id, @PathVariable int seq) {
        return evidence.get(id, seq).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "no evidence " + Evidence.ref(seq) + " in " + id));
    }
}
