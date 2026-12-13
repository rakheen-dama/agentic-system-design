package com.agenticsystemdesign.rag.access;

import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The demo's view of the directory, and the change behind "Sam left on-call":
 * {@code PUT /directory/users/sam/groups {"groups": ["engineering"]}}. The index is not touched; Sam's next
 * question is searched with his new groups.
 */
@RestController
@RequestMapping("/directory")
class DirectoryController {

    private final Directory directory;

    static final String ADMINS = "directory-admins";

    DirectoryController(Directory directory) {
        this.directory = directory;
    }

    @GetMapping("/users")
    List<Directory.User> users() {
        return directory.users();
    }

    /**
     * Group changes are the identity provider's administrators' job, never the user's: without this check anyone
     * could add themselves to an on-call group and widen their own scope (found in review). The caller must be in
     * {@value #ADMINS}; production checks a verified admin token instead of the X-User header.
     */
    @PutMapping("/users/{id}/groups")
    Directory.User setGroups(@RequestHeader(value = "X-User", required = false) String caller,
                             @PathVariable String id, @RequestBody Groups body) {
        if (!isAdmin(caller)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "only " + ADMINS + " may change groups");
        }
        if (body.groups() == null) {
            throw new IllegalArgumentException("groups is required (an empty list removes every membership)");
        }
        directory.setGroups(id, body.groups());
        return directory.users().stream().filter(u -> u.userId().equals(id)).findFirst().orElseThrow();
    }

    private boolean isAdmin(String caller) {
        if (caller == null || caller.isBlank()) {
            return false;
        }
        try {
            return directory.scopeFor(caller).groups().contains(ADMINS);
        } catch (UnknownUserException e) {
            return false;
        }
    }

    @ExceptionHandler(UnknownUserException.class)
    ProblemDetail unknown(UnknownUserException e) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        p.setTitle("unknown-user");
        return p;
    }

    record Groups(Set<String> groups) {
        Groups {
            if (groups != null && groups.stream().anyMatch(g -> g == null || g.isBlank())) {
                throw new IllegalArgumentException("a group name can't be null or blank");
            }
        }
    }
}
