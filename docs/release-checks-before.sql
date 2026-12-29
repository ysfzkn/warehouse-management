-- Depo çıkışı sürümünden (V120-V123) ÖNCE bakılacak listeler. Hiçbir şey yazmaz.
--   psql "$DATABASE_URL" -f docs/release-checks-before.sql
-- Eski şemada çalışır; yeni şemada da yinelenebilir. Açıklaması: docs/RUNBOOK.md, bölüm 3b.

\set ON_ERROR_STOP on
BEGIN TRANSACTION READ ONLY;

\echo '--- 1) Yayından sonraki ilk çalışmada iptal edilecek, süresi dolmuş havale siparişleri'
SELECT order_number AS siparis, bank_transfer_deadline AS son_odeme, grand_total AS tutar
FROM orders
WHERE status = 'PENDING_PAYMENT' AND payment_method = 'BANK_TRANSFER'
  AND bank_transfer_deadline < now() AT TIME ZONE 'Europe/Istanbul'
ORDER BY bank_transfer_deadline;

\echo '--- 2) Siparişe bağlanmadan çıkmış mal ile aynı telefon ve üründe açık sipariş: teslimde stok ikinci kez düşer'
WITH ordered AS (
    SELECT orders.id AS order_id, orders.order_number, orders.status, orders.created_at,
           right(regexp_replace(customer.phone, '\D', '', 'g'), 10) AS phone, wanted.product_id
    FROM orders
    JOIN customers customer ON customer.id = orders.customer_id
    JOIN order_items item ON item.order_id = orders.id
    -- Sette kutu değil, üyeleri çıkar.
    JOIN LATERAL (SELECT item.product_id
                  UNION SELECT member.product_id FROM bundle_items member
                        WHERE member.bundle_id = item.product_id) wanted ON TRUE
    WHERE orders.status IN ('PENDING_PAYMENT', 'PAID', 'PREPARING', 'SHIPPED')
), sent AS (
    SELECT transfer.id, transfer.transfer_date,
           right(regexp_replace(transfer.customer_phone, '\D', '', 'g'), 10) AS phone,
           COALESCE(line.product_id, transfer.product_id) AS product_id,
           COALESCE(line.quantity, transfer.quantity) AS quantity
    FROM stock_transfers transfer
    LEFT JOIN stock_transfer_items line ON line.stock_transfer_id = transfer.id
    WHERE transfer.order_id IS NULL AND transfer.transfer_type = 'CUSTOMER_DELIVERY'
      AND transfer.status = 'COMPLETED'
)
SELECT DISTINCT ordered.order_number AS siparis, ordered.status AS durum, product.name AS urun,
       sent.id AS sevkiyat, receipt.receipt_no AS makbuz, sent.transfer_date AS cikis, sent.quantity AS cikan
FROM ordered
JOIN sent ON sent.phone = ordered.phone AND sent.product_id = ordered.product_id
JOIN products product ON product.id = ordered.product_id
LEFT JOIN delivery_receipts receipt ON receipt.stock_transfer_id = sent.id
WHERE length(ordered.phone) = 10
ORDER BY ordered.order_number, sent.id;

\echo '--- 3) Emanet depodan yola çıkmış, stok satırı yazılmamış kalemler: yeni sürümde stok oynatmaz'
SELECT transfer.id AS sevkiyat, warehouse.name AS depo, product.name AS urun, line.quantity AS adet
FROM stock_transfer_items line
JOIN stock_transfers transfer ON transfer.id = line.stock_transfer_id
JOIN warehouses warehouse ON warehouse.id = transfer.source_warehouse_id
JOIN products product ON product.id = line.product_id
WHERE transfer.status = 'IN_TRANSIT' AND warehouse.warehouse_type = 'EMANET_DEPO' AND line.stock_id IS NULL
ORDER BY transfer.id, line.id;

\echo '--- 4) Bir kısmı çıkmış ve ikinci sevkiyatı hâlâ açık siparişler: payları elle karşılaştırılır'
SELECT orders.order_number AS siparis, orders.status AS durum,
       array_agg(transfer.id ORDER BY transfer.id) FILTER (WHERE transfer.status = 'COMPLETED') AS cikmis,
       array_agg(transfer.id ORDER BY transfer.id) FILTER (WHERE transfer.status <> 'COMPLETED') AS acik
FROM orders
JOIN stock_transfers transfer ON transfer.order_id = orders.id
WHERE transfer.status IN ('COMPLETED', 'IN_TRANSIT', 'PENDING')
GROUP BY orders.id, orders.order_number, orders.status
HAVING bool_or(transfer.status = 'COMPLETED') AND bool_or(transfer.status <> 'COMPLETED')
ORDER BY orders.order_number;

\echo '--- 5) Veritabanındaki son sürümler: V119 yayındaysa V120-V123 sırada olmalıdır'
SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 5;

ROLLBACK;
