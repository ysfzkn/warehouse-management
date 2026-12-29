-- Onaylı depo çıkışı stoğu eksiye düşürebilir: mal gitmiştir, girişi ya da sayımı eksiktir.
--
-- Rezerve ve emanete ayrılan için kısıtlar kalır. Eksi satır varken bu kısıt geri konamaz;
-- geri dönüş önce eksileri sıfırlamayı gerektirir.
ALTER TABLE stocks DROP CONSTRAINT IF EXISTS chk_stocks_quantity_non_negative;

-- Kalemin stoğu 0'ın altına ittiği adet. Eksi stok listesi, buna yol açan makbuzu bununla bulur.
ALTER TABLE stock_transfer_items
    ADD COLUMN IF NOT EXISTS shortage_quantity INTEGER NOT NULL DEFAULT 0
        CONSTRAINT chk_stock_transfer_items_shortage_quantity
        CHECK (shortage_quantity >= 0 AND shortage_quantity <= quantity);
