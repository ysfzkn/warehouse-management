-- Elle yazılan depo fişinin sonradan girilmesi.
--
-- Fiş girilene kadar stok elle düzeltilmiş olabilir; o zaman fiş stoğu ikinci kez düşürmemeli.
-- Düzeltmenin bulunabilmesi için denetim kaydı önceki ve yeni miktarı ayrı alanda taşır.
-- Eski kayıtlarda bu alanlar boş, correction kapalıdır.
ALTER TABLE audit_logs
    ADD COLUMN IF NOT EXISTS old_quantity INTEGER,
    ADD COLUMN IF NOT EXISTS new_quantity INTEGER,
    ADD COLUMN IF NOT EXISTS correction   BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_audit_product_warehouse_created
    ON audit_logs (product_id, warehouse_id, created_at);

-- paper_slip_key, paper_slip_no'nun boşluk, noktalama ve harf büyüklüğünden arındırılmış hâlidir.
ALTER TABLE stock_transfers
    ADD COLUMN IF NOT EXISTS paper_slip_no  VARCHAR(50),
    ADD COLUMN IF NOT EXISTS paper_slip_key VARCHAR(50);

-- Aynı fiş aynı depoda iki kez stok düşürmesin; aynı anda gelen iki kayıttan biri burada durur.
-- İptal edilen sevkiyatın fiş numarası yeniden kullanılabilir.
CREATE UNIQUE INDEX IF NOT EXISTS uq_stock_transfers_paper_slip
    ON stock_transfers (source_warehouse_id, paper_slip_key)
    WHERE paper_slip_key IS NOT NULL AND status <> 'CANCELLED';

ALTER TABLE delivery_receipts
    ADD COLUMN IF NOT EXISTS paper_slip_no VARCHAR(50);

-- Yanlış yazılan fiş numarasının düzeltilmesi de makbuzun geçmişinde görünür.
ALTER TABLE delivery_receipt_revisions
    ADD COLUMN IF NOT EXISTS paper_slip_before VARCHAR(50),
    ADD COLUMN IF NOT EXISTS paper_slip_after  VARCHAR(50);

-- Kullanıcının "stok zaten düzeltilmiş, yalnızca makbuza yaz" seçimiyle stoğa dokunmadan yazılan adet.
--
-- deducted_by_order ile aynı adedi saymaz: o, siparişin kendi tesliminde stoktan düşmüştür. İkisi
-- birlikte kalemi aşsaydı makbuz silinince stoğa eksi adet eklenirdi.
ALTER TABLE stock_transfer_items
    ADD COLUMN IF NOT EXISTS untouched_quantity INTEGER NOT NULL DEFAULT 0
        CONSTRAINT chk_stock_transfer_items_untouched_quantity
        CHECK (untouched_quantity >= 0 AND untouched_quantity + deducted_by_order <= quantity);
