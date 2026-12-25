CREATE SCHEMA mart;
CREATE TABLE mart.cinemas  (cinema_id int PRIMARY KEY, name text NOT NULL UNIQUE, region text NOT NULL);
CREATE TABLE mart.closures (cinema_id int NOT NULL REFERENCES mart.cinemas, closed_from date NOT NULL, closed_to date NOT NULL,
                            reason text NOT NULL, PRIMARY KEY (cinema_id, closed_from));
CREATE TABLE mart.order_facts (
  order_id int PRIMARY KEY, cinema_id int NOT NULL REFERENCES mart.cinemas, cinema text NOT NULL, region text NOT NULL,
  business_day date NOT NULL, channel text NOT NULL, tickets int NOT NULL, ticket_money numeric NOT NULL, snack_money numeric NOT NULL,
  booking_fee numeric NOT NULL, refunded numeric NOT NULL, takings numeric NOT NULL);
CREATE TABLE mart.ticket_facts (
  ticket_id int PRIMARY KEY, order_id int NOT NULL REFERENCES mart.order_facts, cinema_id int NOT NULL REFERENCES mart.cinemas,
  cinema text NOT NULL, region text NOT NULL, business_day date NOT NULL, channel text NOT NULL, kind text NOT NULL,
  price numeric NOT NULL, film text NOT NULL, screen int NOT NULL, starts_at timestamp NOT NULL);
CREATE TABLE mart.snack_facts (
  snack_id int PRIMARY KEY, order_id int NOT NULL REFERENCES mart.order_facts, cinema_id int NOT NULL REFERENCES mart.cinemas,
  cinema text NOT NULL, region text NOT NULL, business_day date NOT NULL, channel text NOT NULL, product text NOT NULL,
  quantity int NOT NULL, amount numeric NOT NULL);

-- The planner's statistics know every region's rows, and its choice of plan shows in the order of an answer. So it gets none.
DO $$ DECLARE c record; BEGIN
  FOR c IN SELECT attrelid::regclass AS t, attname FROM pg_attribute WHERE attnum > 0
           AND attrelid IN ('mart.order_facts'::regclass, 'mart.ticket_facts'::regclass, 'mart.snack_facts'::regclass) LOOP
    EXECUTE format('ALTER TABLE %s ALTER COLUMN %I SET STATISTICS 0', c.t, c.attname);
  END LOOP; END $$;

INSERT INTO mart.cinemas  SELECT id, name, region FROM till.cinemas;
INSERT INTO mart.closures SELECT * FROM till.closures;
-- The tills number orders across all cinemas: whoever sees some of the numbers could count the missing ones. So every id is counted
-- anew within its cinema. A row's place on disk (ctid) would show the same gaps, so CLUSTER stores the rows cinema by cinema.
CREATE TEMP TABLE own_order AS
  SELECT id, cinema_id * 1000000 + row_number() OVER (PARTITION BY cinema_id ORDER BY id) AS order_id FROM till.orders;
INSERT INTO mart.order_facts
  SELECT n.order_id, c.id, c.name, c.region, (o.paid_at - interval '6 hours')::date, o.channel, t.tickets, t.money, s.money,
         o.booking_fee, r.money, t.money + s.money + o.booking_fee - r.money
  FROM till.orders o JOIN own_order n USING (id) JOIN till.cinemas c ON c.id = o.cinema_id
  CROSS JOIN LATERAL (SELECT count(*) AS tickets, coalesce(sum(price), 0) AS money FROM till.tickets WHERE order_id = o.id) t
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount), 0) AS money FROM till.snacks WHERE order_id = o.id) s
  CROSS JOIN LATERAL (SELECT coalesce(sum(amount), 0) AS money FROM till.refunds WHERE order_id = o.id) r;
INSERT INTO mart.ticket_facts
  SELECT o.cinema_id * 1000000 + row_number() OVER (PARTITION BY o.cinema_id ORDER BY t.id), o.order_id, o.cinema_id, o.cinema, o.region,
         o.business_day, o.channel, t.kind, t.price, f.title, s.screen, s.starts_at
  FROM till.tickets t JOIN own_order n ON n.id = t.order_id JOIN mart.order_facts o ON o.order_id = n.order_id
  JOIN till.screenings s ON s.id = t.screening_id JOIN till.films f ON f.id = s.film_id;
INSERT INTO mart.snack_facts
  SELECT o.cinema_id * 1000000 + row_number() OVER (PARTITION BY o.cinema_id ORDER BY x.id), o.order_id, o.cinema_id, o.cinema, o.region,
         o.business_day, o.channel, x.product, x.quantity, x.amount
  FROM till.snacks x JOIN own_order n ON n.id = x.order_id JOIN mart.order_facts o ON o.order_id = n.order_id;
CREATE INDEX ON mart.ticket_facts (order_id);  CREATE INDEX ON mart.snack_facts (order_id);
CLUSTER mart.order_facts USING order_facts_pkey;  CLUSTER mart.ticket_facts USING ticket_facts_pkey;  CLUSTER mart.snack_facts USING snack_facts_pkey;
ANALYZE;
