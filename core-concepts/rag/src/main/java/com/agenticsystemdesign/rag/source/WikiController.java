package com.agenticsystemdesign.rag.source;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The wiki's own UI, for the demo: it has its own authentication, so these requests carry no user. */
@RestController
@RequestMapping("/wiki/docs")
class WikiController {

    private final JdbcSourceWiki wiki;

    WikiController(JdbcSourceWiki wiki) {
        this.wiki = wiki;
    }

    record Summary(String id, String title, long revision, Set<String> groups, boolean retired) { }

    record Body(String body) {
        Body {
            if (body == null) {
                throw new IllegalArgumentException("body is required");
            }
        }
    }

    record Groups(Set<String> groups) {
        Groups {
            if (groups == null) {
                throw new IllegalArgumentException("groups is required");
            }
            if (groups.stream().anyMatch(g -> g == null || g.isBlank())) {
                throw new IllegalArgumentException("a group name can't be null or blank");
            }
        }
    }

    @GetMapping
    List<Summary> list() {
        return wiki.docIds().stream().map(this::get)
                .map(d -> new Summary(d.docId(), d.title(), d.revision(), d.groups(), d.retired())).toList();
    }

    @GetMapping("/{id}")
    SourceDocument get(@PathVariable String id) {
        return wiki.latest(id).orElseThrow(() -> new NoSuchElementException("no document " + id));
    }

    @PutMapping("/{id}")
    Map<String, Long> edit(@PathVariable String id, @RequestBody Body request) {
        return Map.of("revision", wiki.editBody(id, request.body()));
    }

    @PutMapping("/{id}/groups")
    Map<String, Long> share(@PathVariable String id, @RequestBody Groups request) {
        return Map.of("revision", wiki.setGroups(id, request.groups()));
    }

    @DeleteMapping("/{id}")
    Map<String, Long> retire(@PathVariable String id) {
        return Map.of("revision", wiki.retire(id));
    }
}
