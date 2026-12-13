package com.agenticsystemdesign.rag.access;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The company directory: users and their group memberships, read fresh on every question and every tool call.
 * Production reads the identity provider (SCIM, LDAP) or a token's verified group claim; here it is two tables.
 * Changing someone's groups touches nothing in the index: the next search simply filters with the new groups.
 */
@Component
public class Directory {

    private final JdbcClient jdbc;
    private final Clock clock;

    @Autowired
    public Directory(JdbcClient jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    Directory(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @throws UnknownUserException for someone the directory doesn't know */
    public AccessScope scopeFor(String userId) {
        boolean known = jdbc.sql("SELECT count(*) FROM directory_users WHERE user_id = ?")
                .param(userId).query(Long.class).single() > 0;
        if (!known) {
            throw new UnknownUserException(userId);
        }
        List<String> groups = jdbc.sql("SELECT group_name FROM directory_memberships WHERE user_id = ?")
                .param(userId).query(String.class).list();
        return new AccessScope(userId, Set.copyOf(groups), clock.instant());
    }

    public List<User> users() {
        return jdbc.sql("""
                        SELECT u.user_id, u.name,
                               coalesce(array_agg(m.group_name ORDER BY m.group_name)
                                        FILTER (WHERE m.group_name IS NOT NULL), '{}') AS groups
                        FROM directory_users u LEFT JOIN directory_memberships m USING (user_id)
                        GROUP BY u.user_id, u.name ORDER BY u.user_id""")
                .query((rs, n) -> new User(rs.getString("user_id"), rs.getString("name"),
                        new TreeSet<>(List.of((String[]) rs.getArray("groups").getArray()))))
                .list();
    }

    @Transactional
    public void putUser(String userId, String name, Set<String> groups) {
        jdbc.sql("""
                INSERT INTO directory_users (user_id, name) VALUES (?, ?)
                ON CONFLICT (user_id) DO UPDATE SET name = excluded.name""").params(userId, name).update();
        setGroups(userId, groups);
    }

    /** The directory change behind "Sam left the on-call team": nothing in the index moves. */
    @Transactional
    public void setGroups(String userId, Set<String> groups) {
        // Lock the user's row first: two replacements at once must end with one of the two sets, never their
        // union (found in review: with nothing to delete, both inserts would otherwise land).
        boolean known = !jdbc.sql("SELECT user_id FROM directory_users WHERE user_id = ? FOR UPDATE")
                .param(userId).query(String.class).list().isEmpty();
        if (!known) {
            throw new UnknownUserException(userId);
        }
        jdbc.sql("DELETE FROM directory_memberships WHERE user_id = ?").param(userId).update();
        for (String g : new TreeSet<>(groups)) {
            jdbc.sql("INSERT INTO directory_memberships (user_id, group_name) VALUES (?, ?)").params(userId, g)
                    .update();
        }
    }

    public record User(String userId, String name, Set<String> groups) { }
}
