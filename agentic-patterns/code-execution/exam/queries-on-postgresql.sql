-- The last tries of the two queries that H2 2.5 stopped in the exam (H7, H11; Claude Haiku 5.5), word for word.
-- On PostgreSQL 18.7, with QueryTool's two tables and the rows of March, both give the right answer:
-- H7: C-117, C-173, C-220 and C-230. H11: 108.

-- H7
-- Fields: earliest and latest time of day = due + minutes_late (the time the box came in), customer = customer, at most 12 minutes = span of arrival times
-- Lists the customers who got a box in each of the four weeks, whose arrival times differ by at most 12 minutes between the earliest and latest.
WITH arrivals AS (
    SELECT d.customer,
           EXTRACT(EPOCH FROM d.due) / 60 + d.minutes_late AS arrived_min
    FROM deliveries d
    WHERE d.minutes_late IS NOT NULL
),
spans AS (
    SELECT a.customer,
           COUNT(*) AS boxes,
           MIN(a.arrived_min) AS earliest_min,
           MAX(a.arrived_min) AS latest_min,
           MAX(a.arrived_min) - MIN(a.arrived_min) AS span_minutes
    FROM arrivals a
    GROUP BY a.customer
)
SELECT s.customer AS id, c.name,
       TO_CHAR(s.earliest_min / 60 * INTERVAL '1 hour', 'HH24:MI') AS earliest,
       TO_CHAR(s.latest_min / 60 * INTERVAL '1 hour', 'HH24:MI') AS latest,
       s.span_minutes
FROM spans s
JOIN customers c ON c.id = s.customer
WHERE s.boxes = 4 AND s.span_minutes <= 12;

-- H11
WITH RECURSIVE numbered AS (
  SELECT d.id, d.customer, d.week, d.late,
         ROW_NUMBER() OVER (PARTITION BY d.customer ORDER BY d.week) AS rn
  FROM deliveries d
  WHERE d.minutes_late IS NOT NULL
),
chain (id, customer, week, late, rn, voucher) AS (
  SELECT n.id, n.customer, n.week, n.late, n.rn,
         (n.late AND n.rn = 1)
  FROM numbered n
  WHERE n.rn = 1
  UNION ALL
  SELECT n.id, n.customer, n.week, n.late, n.rn,
         (n.late AND NOT c.voucher)
  FROM numbered n
  JOIN chain c ON c.customer = n.customer AND c.rn = n.rn - 1
)
SELECT COUNT(*) AS vouchers
FROM chain
WHERE voucher;
