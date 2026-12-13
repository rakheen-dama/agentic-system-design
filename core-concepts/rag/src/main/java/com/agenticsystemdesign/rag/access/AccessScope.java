package com.agenticsystemdesign.rag.access;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

/**
 * Who is asking and which groups they belong to at the moment of asking. Only {@link Directory} can make one
 * (the constructor is package-private), from the directory's current memberships, so no request body, header or
 * model argument can widen it. Every search takes one.
 */
public final class AccessScope {

    private final String userId;
    private final Set<String> groups;
    private final Instant resolvedAt;

    AccessScope(String userId, Set<String> groups, Instant resolvedAt) {
        this.userId = userId;
        this.groups = Set.copyOf(groups);
        this.resolvedAt = resolvedAt;
    }

    public String userId() {
        return userId;
    }

    public Set<String> groups() {
        return groups;
    }

    /** For {@code group_name = ANY(?)} in SQL. */
    public String[] groupArray() {
        return new TreeSet<>(groups).toArray(String[]::new);
    }

    public boolean canRead(Collection<String> documentGroups) {
        return documentGroups.stream().anyMatch(groups::contains);
    }

    public Instant resolvedAt() {
        return resolvedAt;
    }

    @Override
    public String toString() {
        return userId + new TreeSet<>(groups);
    }
}
