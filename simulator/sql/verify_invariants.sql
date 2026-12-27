-- Tomato Live — Read-Only Dispatch & Capacity Invariant Verification
-- Safe for isolated test databases. Contains ZERO write/DDL/cleanup statements.
-- All checks must return 0 violations (except the informational distribution query at the end).

SELECT 'duplicate_accepted_offers' AS check_name,
       COUNT(*) AS violations
FROM (
    SELECT order_id
    FROM dispatch_offers
    WHERE status = 'ACCEPTED'
    GROUP BY order_id
    HAVING COUNT(*) > 1
) t

UNION ALL

SELECT 'duplicate_pending_offers' AS check_name,
       COUNT(*) AS violations
FROM (
    SELECT order_id
    FROM dispatch_offers
    WHERE status = 'PENDING'
    GROUP BY order_id
    HAVING COUNT(*) > 1
) t

UNION ALL

SELECT 'rider_capacity_violations' AS check_name,
       COUNT(*) AS violations
FROM riders
WHERE active_orders > capacity

UNION ALL

SELECT 'rider_negative_active_orders' AS check_name,
       COUNT(*) AS violations
FROM riders
WHERE active_orders < 0

UNION ALL

SELECT 'rider_active_orders_mismatch' AS check_name,
       COUNT(*) AS violations
FROM riders r
WHERE r.active_orders <> (
    SELECT COUNT(*)
    FROM orders o
    WHERE o.rider_id = r.id
      AND o.status IN ('READY', 'PICKED_UP')
)

UNION ALL

SELECT 'accepted_expired_offers' AS check_name,
       COUNT(*) AS violations
FROM dispatch_offers
WHERE status = 'ACCEPTED'
  AND responded_at IS NOT NULL
  AND responded_at >= expires_at

UNION ALL

SELECT 'terminal_orders_with_pending_offers' AS check_name,
       COUNT(*) AS violations
FROM dispatch_offers d
JOIN orders o ON o.id = d.order_id
WHERE o.status IN ('DELIVERED', 'CANCELLED')
  AND d.status = 'PENDING'

UNION ALL

SELECT 'cancelled_orders_marked_assigned' AS check_name,
       COUNT(*) AS violations
FROM orders
WHERE status = 'CANCELLED'
  AND dispatch_status = 'ASSIGNED';

-- Informational: per-rider offer distribution (baseline for balancing decisions)
SELECT rider_id,
       COUNT(*) AS total_offers,
       COUNT(*) FILTER (WHERE status = 'PENDING') AS pending_offers,
       COUNT(*) FILTER (WHERE status = 'ACCEPTED') AS accepted_offers,
       COUNT(*) FILTER (WHERE status = 'EXPIRED') AS expired_offers
FROM dispatch_offers
GROUP BY rider_id
ORDER BY total_offers DESC
LIMIT 20;
