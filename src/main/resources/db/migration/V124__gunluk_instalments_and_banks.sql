-- Günlük: taksitli satış ve tahsilatı, banka hareketleri, kontrol işareti.
--
-- Plan ayrı tablo değildir: SALE + INSTALMENT ya da OPENING_INSTALMENT olan harekettir.
-- Tahsilatın hangi taksite sayıldığı saklanmaz, en eski vadeden başlayarak hesaplanır.

ALTER TABLE banks ADD COLUMN IF NOT EXISTS iban            VARCHAR(34);
ALTER TABLE banks ADD COLUMN IF NOT EXISTS commission_rate NUMERIC(5,2);
ALTER TABLE banks ADD COLUMN IF NOT EXISTS opening_balance NUMERIC(14,2);
ALTER TABLE banks ADD COLUMN IF NOT EXISTS opening_date    DATE;

ALTER TABLE banks ADD CONSTRAINT chk_banks_commission_rate
    CHECK (commission_rate IS NULL OR commission_rate BETWEEN 0 AND 50);
ALTER TABLE banks ADD CONSTRAINT chk_banks_opening
    CHECK ((opening_balance IS NULL) = (opening_date IS NULL));

ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS counter_bank_id     BIGINT REFERENCES banks (id);
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS customer_name       VARCHAR(120);
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS customer_phone      VARCHAR(20);
-- NULL: girilmedi. Gider yazılmaz; gerçek kesinti banka ödemesinin commission sütunundadır.
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS expected_commission NUMERIC(14,2);
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS plan_id             BIGINT REFERENCES ledger_entries (id);
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS checked_at          TIMESTAMP;
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS checked_by          VARCHAR(100);

ALTER TABLE ledger_entries ADD CONSTRAINT chk_ledger_entries_expected_commission
    CHECK (expected_commission IS NULL OR (expected_commission >= 0 AND expected_commission < amount));

CREATE INDEX IF NOT EXISTS idx_ledger_entries_plan
    ON ledger_entries (plan_id) WHERE plan_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_ledger_entries_counter_bank
    ON ledger_entries (counter_bank_id, entry_date) WHERE counter_bank_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_ledger_entries_bank_date ON ledger_entries (bank_id, entry_date);

-- seq 0 peşinattır; taksitler 1'den başlar.
CREATE TABLE IF NOT EXISTS ledger_instalments (
    id        BIGSERIAL PRIMARY KEY,
    plan_id   BIGINT        NOT NULL REFERENCES ledger_entries (id),
    seq       INT           NOT NULL CHECK (seq >= 0),
    due_date  DATE          NOT NULL,
    amount    NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    CONSTRAINT uk_ledger_instalments_plan_seq UNIQUE (plan_id, seq)
);
