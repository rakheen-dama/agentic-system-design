-- Fields: round = 'B', over forty minutes late = minutes_late > 40, March = week IN (1,2,3,4)
-- Lists the delivery ids of boxes delivered on round B in March that were more than 40 minutes late.
SELECT d.id, d.day, c.name AS customer, d.minutes_late
FROM deliveries d
JOIN customers c ON c.id = d.customer
WHERE d.round = 'B'
  AND d.week IN (1, 2, 3, 4)
  AND d.minutes_late > 40;
