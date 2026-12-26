package com.agenticsystemdesign.memory.log;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.support.WithDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/** H1: everything that the four logins may do beside reading, from the database's own books. Nothing else is there. */
class RightsTest extends WithDatabase {

    /** One line for each login, right and table; the columns if it isn't all of them. Counts what PUBLIC may, too. */
    private static final String RIGHTS = """
            with can as (
              select login, privilege, c.relname, c.relnatts, a.attname
              from unnest(array['assistant', 'writer', 'tidy_up', 'eraser']) login
              cross join unnest(array['INSERT', 'UPDATE', 'REFERENCES']) privilege
              cross join pg_class c join pg_attribute a on a.attrelid = c.oid and attnum > 0 and not attisdropped
              where relnamespace = 'public'::regnamespace and relkind in ('r', 'v', 'm', 'p', 'f')
                and has_column_privilege(login, c.oid, attnum, privilege)
              union all
              select login, privilege, c.relname, 1, 'all of it'
              from unnest(array['assistant', 'writer', 'tidy_up', 'eraser']) login
              cross join unnest(array['DELETE', 'TRUNCATE', 'TRIGGER', 'MAINTAIN']) privilege
              cross join pg_class c
              where relnamespace = 'public'::regnamespace and relkind in ('r', 'v', 'm', 'p', 'f')
                and has_table_privilege(login, c.oid, privilege))
            select login || ' ' || lower(privilege) || ' ' || relname
                   || case when count(*) < relnatts then ' (' || string_agg(attname, ', ' order by attname) || ')'
                           else '' end
            from can group by login, privilege, relname, relnatts order by 1""";

    @Autowired private JdbcClient assistant;
    @Autowired @Qualifier("writer") private Tx writer;
    @Autowired @Qualifier("tidyUpLogin") private Tx tidyUpLogin;
    @Autowired @Qualifier("eraser") private Tx eraser;

    @Test
    void nobodyMayMoreThanTheirWorkNeeds() {
        assertThat(superuser().sql(RIGHTS).query(String.class).list()).containsExactly(
                "eraser delete sentence",
                "eraser update subject (forgotten_at, forgotten_through)",
                "tidy_up insert remark (customer_id, forgotten_through, sentence_id, subject)",
                "writer insert customer",
                "writer insert fact",
                "writer insert message",
                "writer insert remark",
                "writer insert sentence",
                "writer insert subject",
                "writer update fact (place, seen_at, struck_at)",
                "writer update message (state)",
                "writer update remark (place, settled_at, settled_by)");
        assertThat(superuser().sql("""
                select rolname from pg_roles r where rolname in ('assistant', 'writer', 'tidy_up', 'eraser')
                  and (rolsuper or rolcreaterole or rolcreatedb or rolbypassrls
                       or exists (select from pg_auth_members where member = r.oid)
                       or has_schema_privilege(rolname, 'public', 'CREATE'))""").query(String.class).list())
                .as("nor a way to get more").isEmpty();
    }

    @Test
    void eachPartOfTheAppHasTheLoginItIsNamedFor() {
        assertThat(who(assistant)).isEqualTo("assistant");
        assertThat(writer.inTransaction("x", RightsTest::who)).isEqualTo("writer");
        assertThat(tidyUpLogin.inTransaction("x", RightsTest::who)).isEqualTo("tidy_up");
        assertThat(eraser.inTransaction("x", RightsTest::who)).isEqualTo("eraser");
    }

    private static String who(JdbcClient login) {
        return login.sql("select current_user").query(String.class).single();
    }
}
