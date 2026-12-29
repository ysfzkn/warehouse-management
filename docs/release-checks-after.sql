-- Depo çıkışı sürümünden (V120-V123) SONRA bakılacak listeler. Hiçbir şey yazmaz.
--   psql "$DATABASE_URL" -f docs/release-checks-after.sql
-- Açıklaması: docs/RUNBOOK.md, bölüm 3b.

\set ON_ERROR_STOP on
BEGIN TRANSACTION READ ONLY;

\echo '--- 1) Rezervesi, açık sipariş payları ve yoldaki sevkiyatlarla tutmayan satırlar'
\echo '    fark > 0: sahibi bulunamayan rezerve. fark < 0: rezerve, söz verilen maldan az.'
WITH unrecorded AS (
    -- Payı henüz yazılmamış, malını hâlâ bekleyen kalemler. Uygulamadaki kural: set üyeleri, yoksa elle
    -- siparişin depo payları okunur; ikisi de yoksa kalemin tek satırı (OrderAllocationService.snapshotLines).
    SELECT item.id, item.stock_id, item.quantity,
           CASE WHEN item.product_snapshot -> 'reservedMembers' IS NOT NULL
                THEN item.product_snapshot -> 'reservedMembers'
                ELSE item.product_snapshot -> 'allocations' END AS parts
    FROM order_items item JOIN orders ON orders.id = item.order_id
    WHERE NOT EXISTS (SELECT 1 FROM order_stock_allocations share WHERE share.order_item_id = item.id)
      AND (orders.status IN ('PENDING_PAYMENT', 'PAID', 'PREPARING', 'SHIPPED')
           -- Kargodayken iadesi istenen sipariş de; teslim edildiyse mal stoktan çoktan düşmüştür.
           OR (orders.status = 'RETURN_REQUESTED'
               AND NOT EXISTS (SELECT 1 FROM order_status_history history
                               WHERE history.order_id = orders.id AND history.new_status = 'DELIVERED')))
), snapshot_parts AS (
    SELECT id, stock_id, units FROM (
        SELECT unrecorded.id,
               CASE WHEN part ->> 'stockId' ~ '^[0-9]{1,18}$' THEN (part ->> 'stockId')::bigint END AS stock_id,
               CASE WHEN part ->> 'quantity' ~ '^[0-9]{1,9}$' THEN (part ->> 'quantity')::bigint END AS units
        FROM unrecorded CROSS JOIN LATERAL jsonb_array_elements(
            CASE WHEN jsonb_typeof(parts) = 'array' THEN parts ELSE '[]'::jsonb END) AS part
    ) readable
    WHERE stock_id IS NOT NULL AND units > 0
), claims AS (
    SELECT stock_id, quantity - shipped_quantity - released_quantity AS units FROM order_stock_allocations
    UNION ALL
    SELECT stock_id, units FROM snapshot_parts
    UNION ALL
    SELECT stock_id, quantity FROM unrecorded
    WHERE NOT EXISTS (SELECT 1 FROM snapshot_parts part WHERE part.id = unrecorded.id)
    UNION ALL
    SELECT line.stock_id, line.quantity - line.order_quantity
    FROM stock_transfer_items line JOIN stock_transfers transfer ON transfer.id = line.stock_transfer_id
    WHERE transfer.status = 'IN_TRANSIT'
), held AS (SELECT stock_id, SUM(units) AS units FROM claims GROUP BY stock_id)
SELECT stock.id AS stok_satiri, product.name AS urun, warehouse.name AS depo, stock.quantity AS adet,
       stock.reserved_quantity AS rezerve, COALESCE(held.units, 0) AS bilinen_sahipler,
       stock.reserved_quantity - COALESCE(held.units, 0) AS fark
FROM stocks stock
JOIN products product ON product.id = stock.product_id
JOIN warehouses warehouse ON warehouse.id = stock.warehouse_id
LEFT JOIN held ON held.stock_id = stock.id
WHERE stock.reserved_quantity <> COALESCE(held.units, 0)
ORDER BY stock.id;

\echo '--- 2) İkinci kez alınmış, ödeme kuruluşundan elle iade edilecek ödemeler'
SELECT orders.order_number AS siparis, payment.id AS odeme, payment.payment_provider AS kurulus,
       payment.amount AS tutar, payment.created_at AS tarih
FROM payment_transactions payment
JOIN orders ON orders.id = payment.order_id
WHERE payment.status = 'REFUND_PENDING'
ORDER BY payment.created_at;

\echo '--- 3) Eksi stok satırları: önceki sürüme dönmeden önce bu liste boşalmalıdır'
SELECT stock.id AS stok_satiri, product.name AS urun, warehouse.name AS depo, stock.quantity AS adet
FROM stocks stock
JOIN products product ON product.id = stock.product_id
JOIN warehouses warehouse ON warehouse.id = stock.warehouse_id
WHERE stock.quantity < 0
ORDER BY stock.quantity;

ROLLBACK;
