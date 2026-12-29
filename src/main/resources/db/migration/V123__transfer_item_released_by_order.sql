-- İade yüzünden kapanan siparişin yoldaki sevkiyata bıraktığı adet.
--
-- Sevkiyat kapanırken bu adedi stoktan kendisi düşer. Tutulmasaydı, aynı üründen sevkiyat kaydı
-- olmadan çıkmış ve siparişin düşürdüğü adet bu sevkiyatın malı sanılır, stok fazla görünürdü.
-- Eski sevkiyatlarda böyle bir devir yoktur, 0 kalır.
ALTER TABLE stock_transfer_items
    ADD COLUMN IF NOT EXISTS released_by_order INTEGER NOT NULL DEFAULT 0
        CONSTRAINT chk_stock_transfer_items_released_by_order
        CHECK (released_by_order >= 0 AND released_by_order <= quantity);
