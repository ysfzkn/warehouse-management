-- Sipariş kaleminin hangi stok satırından kaç adet ayırdığı.
--
-- order_items.stock_id tek satır tutuyor. Birden fazla depodan ayrılan siparişte teslim ve
-- iptal yalnızca o satıra işleniyor, set üyeleri ise hiç işlenmiyordu; kalan rezerveler
-- sahipsiz kalıyordu. Kalan pay = quantity - shipped_quantity - released_quantity.
--
-- Eski siparişler burada taşınmıyor: payları ilk kullanımda uygulama üretiyor. legacy = TRUE,
-- gerçek dağılımı bilinmediği için kalemin tek stok satırından üretilen paydır.
--
-- product_id, stock_id ve warehouse_id bilerek yabancı anahtar değil: stok satırı silinebiliyor
-- ve bu, siparişin kaydını engellememeli.

CREATE TABLE IF NOT EXISTS order_stock_allocations (
    id                 BIGSERIAL PRIMARY KEY,
    order_item_id      BIGINT    NOT NULL REFERENCES order_items (id) ON DELETE CASCADE,
    product_id         BIGINT    NOT NULL,
    stock_id           BIGINT    NOT NULL,
    warehouse_id       BIGINT    NOT NULL,
    quantity           INTEGER   NOT NULL CHECK (quantity >= 0),
    shipped_quantity   INTEGER   NOT NULL DEFAULT 0 CHECK (shipped_quantity >= 0),
    released_quantity  INTEGER   NOT NULL DEFAULT 0 CHECK (released_quantity >= 0),
    legacy             BOOLEAN   NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_order_stock_allocations_used
        CHECK (shipped_quantity + released_quantity <= quantity)
);

CREATE INDEX IF NOT EXISTS idx_order_stock_allocations_item
    ON order_stock_allocations (order_item_id);
CREATE INDEX IF NOT EXISTS idx_order_stock_allocations_stock
    ON order_stock_allocations (stock_id);

-- Sevkiyat kaleminin, bağlı siparişin payından karşılanan kısmı.
--
-- Yoldaki sevkiyat bu kadarını siparişin rezervesinde bırakır, kendisi yalnızca kalanını ayırır.
ALTER TABLE stock_transfer_items
    ADD COLUMN IF NOT EXISTS order_quantity INTEGER NOT NULL DEFAULT 0
        CONSTRAINT chk_stock_transfer_items_order_quantity
        CHECK (order_quantity >= 0 AND order_quantity <= quantity);

-- order_quantity'nin, stoktan bu sevkiyatla değil siparişin kendi teslimiyle düşmüş kısmı.
--
-- Makbuz azaltılır ya da silinirse bu kadarı stoğa geri konmaz. Eski kayıtlarda bilinmiyor, 0 kalır.
ALTER TABLE stock_transfer_items
    ADD COLUMN IF NOT EXISTS deducted_by_order INTEGER NOT NULL DEFAULT 0
        CONSTRAINT chk_stock_transfer_items_deducted_by_order
        CHECK (deducted_by_order >= 0 AND deducted_by_order <= order_quantity);

-- Yoldaki kalemin satır numarası sabitlenir. Bundan sonra boş numara, malın ayrıldığı satırın
-- silindiği anlamına gelir; o durumda yerine açılan satırın rezervesine dokunulmaz. Emanet depoda
-- ürünün birden çok müşteriye ait satırı olabildiği için numara tahmin edilmez, boş kalır.
UPDATE stock_transfer_items item
SET stock_id = (
    SELECT MIN(stock.id) FROM stocks stock
    WHERE stock.warehouse_id = transfer.source_warehouse_id
      AND stock.product_id = item.product_id)
FROM stock_transfers transfer
JOIN warehouses source ON source.id = transfer.source_warehouse_id
WHERE transfer.id = item.stock_transfer_id
  AND transfer.status = 'IN_TRANSIT'
  AND item.stock_id IS NULL
  AND source.warehouse_type <> 'EMANET_DEPO';

-- Geçiş anında rezerve tutan bağlı sevkiyatlar: yoldakiler ve planlı çıkışlar. Onay durumuna
-- bakılmaz; onay bekleyen yeni sevkiyat PENDING'dir ve bir şey ayırmamıştır, silme onayı
-- bekleyen ise IN_TRANSIT kalır ve rezervesi durur.
--
-- Değer eski kuralla yazılır: kalem adedi ile siparişin aynı stok satırındaki adedinin küçüğü.
-- Boş kalsaydı sevkiyat siparişin rezervesini kendisininmiş gibi kapatır, siparişin payı açık
-- kalır ve mal iki kez düşerdi. Kalemin satır numarası boşsa uygulama ürünün o depodaki
-- satırını kullanıyordu.
UPDATE stock_transfer_items item
SET order_quantity = LEAST(item.quantity, held.quantity)
FROM (
    SELECT shipped.id, SUM(ordered.quantity) AS quantity
    FROM stock_transfer_items shipped
    JOIN stock_transfers transfer ON transfer.id = shipped.stock_transfer_id
    JOIN order_items ordered
      ON ordered.order_id = transfer.order_id
     AND ordered.stock_id = COALESCE(shipped.stock_id, (
            SELECT MIN(stock.id) FROM stocks stock
            WHERE stock.warehouse_id = transfer.source_warehouse_id
              AND stock.product_id = shipped.product_id))
    WHERE transfer.status = 'IN_TRANSIT'
    GROUP BY shipped.id
) held
WHERE held.id = item.id;
