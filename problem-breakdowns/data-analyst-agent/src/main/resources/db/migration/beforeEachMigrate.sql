-- V3 lets the logins read the fact tables, and then switches row security on. Autovacuum comes by after V2 has filled them: a worker that
-- comes between the two holds a fact table and waits for V3, and V3 then waits for that table. Postgres ends one of them, maybe V3, and
-- the app doesn't start. So V3 gets the three tables first, and a worker that comes later passes them by.
-- Flyway runs this file in the transaction of the migration that follows (Event.BEFORE_EACH_MIGRATE in its API), so the locks last until
-- V3 ends. It does nothing before any other migration: V2 makes the fact tables, V3 makes mart.access.
DO $$ BEGIN
  IF to_regclass('mart.snack_facts') IS NOT NULL AND to_regclass('mart.access') IS NULL THEN
    LOCK TABLE mart.order_facts, mart.ticket_facts, mart.snack_facts IN ACCESS EXCLUSIVE MODE;
  END IF; END $$;
