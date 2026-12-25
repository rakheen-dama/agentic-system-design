REVOKE ALL ON DATABASE saltmarsh FROM PUBLIC;   -- CONNECT and TEMP included
REVOKE ALL ON SCHEMA public FROM PUBLIC;
-- Nobody but us may call a function that Postgres itself marks as having effects (VOLATILE): sleeping, locking, writing to the log
-- of changes, ending sessions, exporting snapshots, large objects. A rule over the catalogue, not a list of names. The activity counters
-- go too: they count index entries that row security drops afterwards, which gave away a hidden cinema's orders exactly.
DO $$ DECLARE f regprocedure; BEGIN
  FOR f IN SELECT p.oid::regprocedure FROM pg_proc p WHERE p.prokind = 'f' AND (p.provolatile = 'v' OR p.proname LIKE 'pg\_stat\_get\_%') LOOP
    EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC', f);
  END LOOP; END $$;

CREATE ROLE desk_all    LOGIN PASSWORD '${allPassword}'    CONNECTION LIMIT 3;
CREATE ROLE desk_coast  LOGIN PASSWORD '${coastPassword}'  CONNECTION LIMIT 3;
CREATE ROLE desk_inland LOGIN PASSWORD '${inlandPassword}' CONNECTION LIMIT 3;
CREATE ROLE desk_plan   LOGIN PASSWORD '${planPassword}'   CONNECTION LIMIT 3;     -- asks for plans, and sees no rows
CREATE ROLE desk_app    LOGIN PASSWORD '${appPassword}'    CONNECTION LIMIT 12;    -- our own records, and the watchdog
CREATE ROLE desk_shared LOGIN PASSWORD '${sharedPassword}' CONNECTION LIMIT 1;     -- the comparison of episode 5
GRANT CONNECT ON DATABASE saltmarsh TO desk_all, desk_coast, desk_inland, desk_plan, desk_app, desk_shared;
DO $$ DECLARE r text; BEGIN
  FOREACH r IN ARRAY ARRAY['desk_all', 'desk_coast', 'desk_inland', 'desk_plan', 'desk_shared'] LOOP
    EXECUTE format('ALTER ROLE %I SET search_path = mart', r);
    EXECUTE format('ALTER ROLE %I SET max_parallel_workers_per_gather = 0', r);
    EXECUTE format('ALTER ROLE %I SET temp_file_limit = ''64MB''', r);             -- only a superuser may change these two
    EXECUTE format('ALTER ROLE %I SET log_min_messages = ''fatal''', r);           -- an error can quote 100 MB into the server's log
  END LOOP; END $$;
GRANT pg_signal_backend TO desk_app;
GRANT EXECUTE ON FUNCTION pg_terminate_backend(int, bigint) TO desk_app;

CREATE TABLE mart.access (login name NOT NULL, cinema_id int NOT NULL REFERENCES mart.cinemas, PRIMARY KEY (login, cinema_id));
INSERT INTO mart.access
  SELECT 'desk_all', cinema_id FROM mart.cinemas UNION ALL
  SELECT 'desk_' || lower(region), cinema_id FROM mart.cinemas;                    -- desk_plan has no line, so it sees nothing
GRANT USAGE ON SCHEMA mart TO desk_all, desk_coast, desk_inland, desk_plan;
GRANT SELECT ON ALL TABLES IN SCHEMA mart TO desk_all, desk_coast, desk_inland, desk_plan;
GRANT USAGE ON SCHEMA till TO desk_all;  GRANT SELECT ON ALL TABLES IN SCHEMA till TO desk_all;

ALTER TABLE mart.access       ENABLE ROW LEVEL SECURITY;
ALTER TABLE mart.order_facts  ENABLE ROW LEVEL SECURITY;
ALTER TABLE mart.ticket_facts ENABLE ROW LEVEL SECURITY;
ALTER TABLE mart.snack_facts  ENABLE ROW LEVEL SECURITY;
CREATE POLICY own ON mart.access USING (login = session_user);
CREATE POLICY own ON mart.order_facts  TO desk_all, desk_coast, desk_inland, desk_plan USING (cinema_id IN (SELECT cinema_id FROM mart.access));
CREATE POLICY own ON mart.ticket_facts TO desk_all, desk_coast, desk_inland, desk_plan USING (cinema_id IN (SELECT cinema_id FROM mart.access));
CREATE POLICY own ON mart.snack_facts  TO desk_all, desk_coast, desk_inland, desk_plan USING (cinema_id IN (SELECT cinema_id FROM mart.access));

CREATE SCHEMA gate;
CREATE FUNCTION gate.open_query(q text) RETURNS refcursor LANGUAGE plpgsql STABLE AS $$
  DECLARE answer refcursor := 'answer';
  BEGIN OPEN answer NO SCROLL FOR EXECUTE q; RETURN answer; END $$;
CREATE FUNCTION gate.explain_query(q text) RETURNS json LANGUAGE plpgsql AS $$     -- VOLATILE: a STABLE one may not EXPLAIN
  DECLARE c refcursor; plan json;
  BEGIN OPEN c FOR EXECUTE 'EXPLAIN (VERBOSE, COSTS OFF, FORMAT JSON) ' || q; FETCH c INTO plan; CLOSE c; RETURN plan; END $$;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA gate FROM PUBLIC;
GRANT USAGE ON SCHEMA gate TO desk_all, desk_coast, desk_inland, desk_plan, desk_shared;
GRANT EXECUTE ON FUNCTION gate.open_query(text) TO desk_all, desk_coast, desk_inland, desk_shared;
GRANT EXECUTE ON FUNCTION gate.explain_query(text) TO desk_plan;

-- Episode 5's comparison: one login for everybody, told by a setting who is asking. set_config is given back to all, on purpose: the
-- same statement switches the shared login, and changes nothing under a login of one's own.
GRANT EXECUTE ON FUNCTION set_config(text, text, boolean) TO desk_all, desk_coast, desk_inland, desk_plan, desk_shared;
GRANT USAGE ON SCHEMA mart TO desk_shared;  GRANT SELECT ON mart.order_facts TO desk_shared;
CREATE POLICY by_setting ON mart.order_facts TO desk_shared USING (region = current_setting('desk.region', true));
