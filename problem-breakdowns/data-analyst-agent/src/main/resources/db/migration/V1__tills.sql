CREATE SCHEMA till;
SET search_path = till;
CREATE TABLE cinemas (id int PRIMARY KEY, name text NOT NULL UNIQUE, region text NOT NULL, screens int NOT NULL);
CREATE TABLE closures (cinema_id int NOT NULL REFERENCES cinemas, closed_from date NOT NULL, closed_to date NOT NULL, reason text NOT NULL, PRIMARY KEY (cinema_id, closed_from));
CREATE TABLE films (id int PRIMARY KEY, title text NOT NULL UNIQUE, certificate text NOT NULL, released_on date NOT NULL);
CREATE TABLE screenings (id int PRIMARY KEY, cinema_id int NOT NULL REFERENCES cinemas, film_id int NOT NULL REFERENCES films, screen int NOT NULL, starts_at timestamp NOT NULL, seats int NOT NULL);
CREATE TABLE orders (id int PRIMARY KEY, cinema_id int NOT NULL REFERENCES cinemas, paid_at timestamp NOT NULL, channel text NOT NULL, booking_fee numeric(8,2) NOT NULL);
CREATE TABLE tickets (id int PRIMARY KEY, order_id int NOT NULL REFERENCES orders, screening_id int NOT NULL REFERENCES screenings, kind text NOT NULL, price numeric(8,2) NOT NULL);
CREATE TABLE snacks (id int PRIMARY KEY, order_id int NOT NULL REFERENCES orders, product text NOT NULL, quantity int NOT NULL, amount numeric(8,2) NOT NULL);
CREATE TABLE refunds (id int PRIMARY KEY, order_id int NOT NULL REFERENCES orders, amount numeric(8,2) NOT NULL, refunded_at timestamp NOT NULL, reason text NOT NULL);

-- a stable pseudo-random number from 0 to 99, the same on every machine
CREATE FUNCTION h(k text) RETURNS int LANGUAGE sql IMMUTABLE AS $$ SELECT ('x' || substr(md5(k), 1, 7))::bit(28)::int % 100 $$;
INSERT INTO cinemas VALUES (1,'Gull Point','Coast',3),(2,'Ferry Road','Coast',3),(3,'Tidewell','Coast',2),(4,'Lantern Quay','Coast',2),
 (5,'Millfold','Inland',3),(6,'Old Granary','Inland',2),(7,'Highcombe','Inland',2),(8,'Nettlebridge','Inland',2);
INSERT INTO closures VALUES (4,'2026-03-09','2026-03-29','flood repairs');
INSERT INTO films VALUES (1,'The Salt Road','12A','2026-01-02'),(2,'Paper Lanterns','PG','2026-01-16'),(3,'Nine Minutes to Dover','15','2026-02-06'),
 (4,'Bramble and the Moon','U','2026-02-13'),(5,'The Quiet Ferryman','12A','2026-03-06'),(6,'Hollow Crown Lane','18','2026-03-20'),(7,'Otters!','U','2026-04-03');
-- screenings: three a day per screen; late show at 00:20 after Friday and Saturday on screen 1
INSERT INTO screenings
SELECT row_number() OVER (ORDER BY day, c.id, s, slot), c.id,
  (SELECT f.id FROM films f WHERE f.released_on <= day ORDER BY f.released_on DESC, f.id OFFSET ((s + slot + c.id) % least(3, (SELECT count(*) FROM films WHERE released_on <= day))) LIMIT 1),
  s, CASE slot WHEN 1 THEN day + time '14:15' WHEN 2 THEN day + time '17:30' WHEN 3 THEN day + time '20:30' ELSE day + 1 + time '00:20' END,
  CASE s WHEN 1 THEN 90 WHEN 2 THEN 64 ELSE 48 END
FROM (SELECT d::date AS day FROM generate_series('2026-01-02'::timestamp, '2026-04-13', '1 day') d) days, cinemas c, generate_series(1, c.screens) s, generate_series(1,4) slot
WHERE (slot < 4 OR (s = 1 AND extract(isodow FROM day) IN (5,6)))
  AND NOT EXISTS (SELECT 1 FROM closures x WHERE x.cinema_id = c.id AND day BETWEEN x.closed_from AND x.closed_to);
-- orders: 2 to 14 a screening, more at weekends and in the evening
CREATE TEMP TABLE o AS
SELECT row_number() OVER (ORDER BY s.id, n) AS id, s.id AS screening_id, s.cinema_id, s.starts_at, n
FROM screenings s, generate_series(1, 14) n
WHERE n <= 1 + h('p' || s.cinema_id) / 40 + h('s' || s.id) / 34
   + CASE WHEN extract(isodow FROM s.starts_at - interval '6 hours') IN (5,6,7) THEN 3 ELSE 0 END
   + CASE WHEN extract(hour FROM s.starts_at) IN (20, 0) THEN 2 ELSE 0 END;
INSERT INTO orders SELECT id, cinema_id,
  starts_at - make_interval(mins => CASE WHEN extract(hour FROM starts_at) = 0 THEN 1 + h('m'||id) % 19 ELSE 2 + h('m'||id) % 40 END),
  CASE WHEN h('c'||id) < 35 THEN 'ONLINE' ELSE 'COUNTER' END, CASE WHEN h('c'||id) < 35 THEN 0.90 ELSE 0 END FROM o;
INSERT INTO tickets SELECT row_number() OVER (ORDER BY o.id, t), o.id, o.screening_id, k.kind, k.price
FROM o, generate_series(1, 1 + h('t'||o.id) % 4) t,
 LATERAL (SELECT CASE WHEN h('k'||o.id||'-'||t) < 60 OR t = 1 THEN 'ADULT' WHEN h('k'||o.id||'-'||t) < 80 THEN 'CHILD' ELSE 'STUDENT' END AS kind) a,
 LATERAL (SELECT a.kind, CASE a.kind WHEN 'ADULT' THEN 9.50 WHEN 'CHILD' THEN 6.00 ELSE 7.50 END AS price) k;
INSERT INTO snacks SELECT row_number() OVER (ORDER BY o.id, l), o.id, p.product, p.q, p.q * p.price
FROM o, generate_series(1, greatest(0, h('l'||o.id) % 5 - 1)) l,
 LATERAL (SELECT (ARRAY['Popcorn','Cola','Ice cream','Nachos'])[1 + (h('x'||o.id) + l) % 4] AS product, 1 + h('q'||o.id||'-'||l) % 2 AS q,
   (ARRAY[5.20,3.40,3.80,5.90])[1 + (h('x'||o.id) + l) % 4] AS price) p;
-- refunds: one order in fifty gives its tickets back; on Saturday 11 April the projector at Ferry Road failed at 20:30, screens 1 and 2
INSERT INTO refunds SELECT row_number() OVER (ORDER BY id), id, amount, paid_at + make_interval(mins => 30 + h('r'||id)), reason FROM (
  SELECT o.id, o.paid_at, (SELECT sum(price) FROM tickets WHERE order_id = o.id) + o.booking_fee AS amount,
    CASE WHEN f.failed THEN 'projector failure' ELSE 'customer cancelled' END AS reason
  FROM orders o, LATERAL (SELECT EXISTS (SELECT 1 FROM tickets t JOIN screenings s ON s.id = t.screening_id WHERE t.order_id = o.id AND s.cinema_id = 2 AND s.screen IN (1,2) AND s.starts_at = '2026-04-11 20:30') AS failed) f
  WHERE f.failed OR h('f'||o.id) < 3) x;
DROP FUNCTION h;
CREATE INDEX ON orders (paid_at); CREATE INDEX ON tickets (order_id); CREATE INDEX ON snacks (order_id); CREATE INDEX ON refunds (order_id); CREATE INDEX ON tickets (screening_id);
ANALYZE;
