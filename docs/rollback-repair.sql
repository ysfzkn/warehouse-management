-- Geri dönüşten sonra yeni sürüm yeniden açılmadan önce çalıştırılacak onarım.
--
-- Eski sürüm yeni şemada çalışır ama iki şeyi yazmaz: bağlı sevkiyatın sipariş payını
-- (stock_transfer_items.order_quantity) ve kapattığı siparişin payını (order_stock_allocations).
-- V120 bunları yalnız ilk yayında onarır. Onarılmazsa yeni sürüm başka siparişin rezervesini siler.
--
-- Kullanım (uygulama kapalıyken):
--   deneme : psql "$DATABASE_URL" -v baslangic="2027-01-05 14:30" -f docs/rollback-repair.sql
--   gerçek : psql "$DATABASE_URL" -v baslangic="2027-01-05 14:30" -v uygula=evet -f docs/rollback-repair.sql
--
-- baslangic: eski sürümün açıldığı an, Türkiye saatiyle. Gereklidir, çünkü yeni sürüm de payı kalmamış
--   siparişin sevkiyatına bilerek order_quantity = 0 yazar; o kayıtlar eski sürümünkinden ayırt edilemez.
--   Aynı biçimde, eski sürümden önce KEEP_ORDER iadesiyle yeniden açılmış pay da doğrudur.
-- bitis: eski sürümün kapandığı an; verilmezse şimdi. Yeni sürüm açıldıktan sonra yeniden çalıştırılırsa verilmelidir.
--
-- Tek işlemdir ve yinelenebilir. uygula=evet verilmezse her şey geri alınır. stocks tablosuna dokunmaz.

\set ON_ERROR_STOP on
\if :{?baslangic}
\else
  \echo 'HATA: -v baslangic="YYYY-AA-GG SS:DD" verilmedi. Hiçbir şey yapılmadı.'
  \quit
\endif
\if :{?uygula}
\else
  \set uygula hayir
\endif
\if :{?bitis}
\else
  \set bitis ''
\endif

BEGIN;

CREATE TEMP TABLE repair_window ON COMMIT DROP AS
SELECT :'baslangic'::timestamp AS started_at,
       COALESCE(NULLIF(:'bitis', '')::timestamp, now() AT TIME ZONE 'Europe/Istanbul') AS ended_at;

\echo '--- 0) Aralık. "son_hareket" aralığın içinde değilse saat yanlış verilmiştir.'
SELECT started_at AS baslangic, ended_at AS bitis,
       (SELECT MAX(created_at) FROM order_status_history) AS son_hareket
FROM repair_window;

-- ─── (a) Eski sürümün rezerve ettiği bağlı sevkiyatlar ──────────────────────
--
-- Eski sürüm sevkiyatı planlarken ya da yola çıkarırken TRANSFER_START yazar. Sevkiyatın kendi tarihi
-- yetmez: geri dönüşten önce açılıp eski sürümde yola çıkan sevkiyatın payı da yazılmamıştır.
--
-- released_by_order > 0 (V123) olan kalem eski sayılmaz: siparişi iadeyle kapanmış, payını yeni sürüm
-- sevkiyata bırakmıştır; oradaki order_quantity = 0 doğrudur. Eski sürüm bu sütunu tanımaz. Böyle bir
-- sevkiyatı tamamlarsa stok ve rezerve doğru düşer. İptal eder ya da silerse siparişin adedi kadarını
-- hâlâ siparişin sanıp rezervede bırakır; sahipsiz kalan rezerve 4. listede görünür.
CREATE TEMP TABLE repair_lines ON COMMIT DROP AS
SELECT line.id, line.quantity, transfer.id AS transfer_id, transfer.order_id,
       COALESCE(line.stock_id, CASE WHEN source.warehouse_type <> 'EMANET_DEPO' THEN product_row.id END)
           AS stock_id,
       -- V120 ile aynı kural: satır numarası boşsa eski sürüm ürünün o depodaki satırını kullanıyordu.
       COALESCE(line.stock_id, product_row.id) AS reserved_row
FROM stock_transfer_items line
JOIN stock_transfers transfer ON transfer.id = line.stock_transfer_id
JOIN warehouses source ON source.id = transfer.source_warehouse_id
CROSS JOIN repair_window
LEFT JOIN LATERAL (
    SELECT MIN(stock.id) AS id FROM stocks stock
    WHERE stock.warehouse_id = transfer.source_warehouse_id AND stock.product_id = line.product_id
) product_row ON TRUE
WHERE transfer.status = 'IN_TRANSIT'
  AND line.order_quantity = 0
  AND line.released_by_order = 0
  AND (transfer.created_at BETWEEN started_at AND ended_at
       OR EXISTS (SELECT 1 FROM audit_logs log
                  WHERE log.action = 'TRANSFER_START' AND log.entity_type = 'StockTransfer'
                    AND log.entity_id = transfer.id AND log.created_at BETWEEN started_at AND ended_at));

CREATE TEMP TABLE repair_line_shares ON COMMIT DROP AS
SELECT line.id, line.transfer_id, line.order_id, line.reserved_row AS stock_id, line.quantity,
       LEAST(line.quantity, SUM(ordered.quantity))::integer AS order_quantity
FROM repair_lines line
JOIN order_items ordered ON ordered.order_id = line.order_id AND ordered.stock_id = line.reserved_row
GROUP BY line.id, line.transfer_id, line.order_id, line.reserved_row, line.quantity;

\echo '--- 1) Sipariş payı yazılacak sevkiyat kalemleri'
SELECT share.transfer_id AS sevkiyat, share.id AS kalem, orders.order_number AS siparis,
       share.stock_id AS stok_satiri, share.quantity AS adet, share.order_quantity AS yazilacak_pay
FROM repair_line_shares share JOIN orders ON orders.id = share.order_id
ORDER BY share.transfer_id, share.id;

UPDATE stock_transfer_items line SET stock_id = repair.stock_id
FROM repair_lines repair
WHERE repair.id = line.id AND line.stock_id IS NULL AND repair.stock_id IS NOT NULL;

UPDATE stock_transfer_items line SET order_quantity = repair.order_quantity
FROM repair_line_shares repair WHERE repair.id = line.id;

-- ─── (b) Eski sürümün kapattığı siparişlerin açık kalmış payları ────────────
--
-- Kapanışı durum geçmişi söyler; siparişin bugünkü durumu yetmez, çünkü teslim edilmiş siparişin
-- KEEP_ORDER iadesiyle açılmış payı doğrudur. Reddedilen iade talebinin DELIVERED kaydı teslim değildir.
CREATE TEMP TABLE repair_closed_orders ON COMMIT DROP AS
SELECT history.order_id,
       MAX(history.created_at) FILTER (WHERE history.new_status = 'DELIVERED') AS delivered_at,
       COALESCE(BOOL_OR(history.new_status <> 'DELIVERED'), FALSE) AS ended
FROM order_status_history history
JOIN orders ON orders.id = history.order_id
CROSS JOIN repair_window
WHERE history.created_at BETWEEN started_at AND ended_at
  AND history.new_status IN ('DELIVERED', 'CANCELLED', 'RETURNED', 'REFUNDED')
  AND NOT (history.new_status = 'DELIVERED' AND history.old_status IS NOT DISTINCT FROM 'RETURN_REQUESTED')
  AND orders.status IN ('DELIVERED', 'RETURN_REQUESTED', 'CANCELLED', 'RETURNED', 'REFUNDED')
GROUP BY history.order_id;

-- Teslimden sonra KEEP_ORDER ile dönen mal siparişe yeniden ayrılmıştır; sipariş sonra kapanmadıysa
-- o kadar pay açık kalır.
CREATE TEMP TABLE repair_kept ON COMMIT DROP AS
SELECT closed.order_id, shipped.stock_id, SUM(back.quantity) AS units
FROM repair_closed_orders closed
JOIN stock_transfers transfer ON transfer.order_id = closed.order_id
JOIN transfer_returns returned ON returned.stock_transfer_id = transfer.id
JOIN transfer_return_items back ON back.transfer_return_id = returned.id
JOIN stock_transfer_items shipped ON shipped.id = back.stock_transfer_item_id
WHERE NOT closed.ended
  AND returned.order_outcome = 'KEEP_ORDER'
  AND returned.created_at >= closed.delivered_at
GROUP BY closed.order_id, shipped.stock_id;

CREATE TEMP TABLE repair_shares ON COMMIT DROP AS
SELECT open.id, open.order_id, open.product_id, open.stock_id, open.delivered,
       LEAST(open.units, GREATEST(0, open.on_row - COALESCE(kept.units, 0) - open.before))::integer AS close_units
FROM (
    SELECT share.id, item.order_id, share.product_id, share.stock_id,
           closed.delivered_at IS NOT NULL AS delivered, remaining.units,
           SUM(remaining.units) OVER (PARTITION BY item.order_id, share.stock_id) AS on_row,
           SUM(remaining.units) OVER (PARTITION BY item.order_id, share.stock_id ORDER BY share.id)
               - remaining.units AS before
    FROM order_stock_allocations share
    JOIN order_items item ON item.id = share.order_item_id
    JOIN repair_closed_orders closed ON closed.order_id = item.order_id
    CROSS JOIN LATERAL (
        SELECT share.quantity - share.shipped_quantity - share.released_quantity AS units) remaining
    WHERE remaining.units > 0
) open
LEFT JOIN repair_kept kept ON kept.order_id = open.order_id AND kept.stock_id = open.stock_id;
DELETE FROM repair_shares WHERE close_units = 0;

\echo '--- 2) Kapatılacak sipariş payları'
SELECT orders.order_number AS siparis, orders.status AS durum, share.id AS pay, share.product_id AS urun,
       share.stock_id AS stok_satiri, share.close_units AS adet,
       CASE WHEN share.delivered THEN 'çıktı' ELSE 'bırakıldı' END AS yazilacak
FROM repair_shares share JOIN orders ON orders.id = share.order_id
ORDER BY orders.order_number, share.id;

UPDATE order_stock_allocations share
SET shipped_quantity  = share.shipped_quantity  + CASE WHEN repair.delivered THEN repair.close_units ELSE 0 END,
    released_quantity = share.released_quantity + CASE WHEN repair.delivered THEN 0 ELSE repair.close_units END
FROM repair_shares repair WHERE repair.id = share.id;

-- ─── Sonuç denetimi: betik bunları değiştirmez, kişi bakar ──────────────────

\echo '--- 3) Kapanmış siparişte açık kalan paylar. Beklenen: KEEP_ORDER iadesiyle yeniden ayrılanlar.'
SELECT orders.order_number AS siparis, orders.status AS durum, share.product_id AS urun,
       share.stock_id AS stok_satiri,
       share.quantity - share.shipped_quantity - share.released_quantity AS acik_adet
FROM order_stock_allocations share
JOIN order_items item ON item.id = share.order_item_id
JOIN orders ON orders.id = item.order_id
WHERE orders.status IN ('DELIVERED', 'RETURN_REQUESTED', 'CANCELLED', 'RETURNED', 'REFUNDED')
  AND share.quantity - share.shipped_quantity - share.released_quantity > 0
ORDER BY orders.order_number, share.id;

-- Eski sürüm yalnız kalemin tek satırını çözüyordu. Setin üyelerinin, ikinci deponun ve RETURNED yapılan
-- siparişin rezervesi satırda sahipsiz kalmış olabilir.
\echo '--- 4) Rezervesi, bilinen sahiplerinin toplamıyla tutmayan stok satırları'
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
       stock.reserved_quantity AS rezerve, COALESCE(held.units, 0) AS bilinen_sahipler
FROM stocks stock
JOIN products product ON product.id = stock.product_id
JOIN warehouses warehouse ON warehouse.id = stock.warehouse_id
LEFT JOIN held ON held.stock_id = stock.id
WHERE stock.reserved_quantity <> COALESCE(held.units, 0)
ORDER BY stock.id;

SELECT :'uygula' = 'evet' AS kalici \gset
\if :kalici
  COMMIT;
  \echo 'BİTTİ: değişiklikler yazıldı.'
\else
  ROLLBACK;
  \echo 'DENEME: hiçbir şey yazılmadı. Kalıcı yapmak için -v uygula=evet ekleyin.'
\endif
