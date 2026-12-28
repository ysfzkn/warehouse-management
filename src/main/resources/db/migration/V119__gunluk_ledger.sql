-- Günlük modülü: mağazaların gelir, gider, kasa ve bankaya yatan parasını tek defterde tutar.
--
-- Bütün para hareketleri ledger_entries içindedir; kasa bakiyesi ve toplamlar saklanmaz,
-- hareketlerden hesaplanır. Hiçbir hareket silinmez, iptal edilir.

CREATE TABLE IF NOT EXISTS branches (
    id      BIGSERIAL PRIMARY KEY,
    name    VARCHAR(100) NOT NULL,
    active  BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uk_branches_name UNIQUE (name)
);

CREATE TABLE IF NOT EXISTS cash_registers (
    id            BIGSERIAL PRIMARY KEY,
    branch_id     BIGINT        NOT NULL REFERENCES branches (id),
    name          VARCHAR(100)  NOT NULL,
    opening_cash  NUMERIC(14,2) NOT NULL,
    opening_date  DATE          NOT NULL,
    active        BOOLEAN       NOT NULL DEFAULT TRUE,
    version       BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uk_cash_registers_branch_name UNIQUE (branch_id, name)
);

CREATE TABLE IF NOT EXISTS banks (
    id      BIGSERIAL PRIMARY KEY,
    name    VARCHAR(100) NOT NULL,
    active  BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uk_banks_name UNIQUE (name)
);

CREATE TABLE IF NOT EXISTS expense_categories (
    id      BIGSERIAL PRIMARY KEY,
    name    VARCHAR(100) NOT NULL,
    active  BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uk_expense_categories_name UNIQUE (name)
);

-- "Erişim yok" ayrı bir seviye değil, satırın olmamasıdır.
CREATE TABLE IF NOT EXISTS branch_grants (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    branch_id  BIGINT      NOT NULL REFERENCES branches (id),
    level      VARCHAR(10) NOT NULL,
    CONSTRAINT uk_branch_grants_user_branch UNIQUE (user_id, branch_id)
);

CREATE TABLE IF NOT EXISTS day_closings (
    id             BIGSERIAL PRIMARY KEY,
    register_id    BIGINT        NOT NULL REFERENCES cash_registers (id),
    closing_date   DATE          NOT NULL,
    expected       NUMERIC(14,2) NOT NULL,
    counted        NUMERIC(14,2) NOT NULL CHECK (counted >= 0),
    closed_by      VARCHAR(100)  NOT NULL,
    closed_at      TIMESTAMP     NOT NULL,
    reopened_by    VARCHAR(100),
    reopened_at    TIMESTAMP,
    reopen_reason  VARCHAR(300)
);

-- Geri açılan kapanış kayıtta kalır; aynı gün yeniden kapatılabilsin diye yalnızca geçerli olan tekildir.
CREATE UNIQUE INDEX IF NOT EXISTS uk_day_closings_active
    ON day_closings (register_id, closing_date) WHERE reopened_at IS NULL;

CREATE TABLE IF NOT EXISTS ledger_entries (
    id                   BIGSERIAL PRIMARY KEY,
    type                 VARCHAR(30)   NOT NULL,
    method               VARCHAR(10),
    entry_date           DATE          NOT NULL,
    amount               NUMERIC(14,2) NOT NULL,
    register_id          BIGINT REFERENCES cash_registers (id),
    counter_register_id  BIGINT REFERENCES cash_registers (id),
    bank_id              BIGINT REFERENCES banks (id),
    category_id          BIGINT REFERENCES expense_categories (id),
    description          VARCHAR(300),
    search_text          TEXT,
    settlement_id        BIGINT REFERENCES ledger_entries (id),
    commission           NUMERIC(14,2) NOT NULL DEFAULT 0,
    refund_deducted      NUMERIC(14,2) NOT NULL DEFAULT 0,
    closing_id           BIGINT REFERENCES day_closings (id),
    request_id           UUID,
    created_by           VARCHAR(100)  NOT NULL,
    created_at           TIMESTAMP     NOT NULL,
    updated_at           TIMESTAMP,
    cancelled_at         TIMESTAMP,
    cancelled_by         VARCHAR(100),
    cancel_reason        VARCHAR(300),
    version              BIGINT        NOT NULL DEFAULT 0,
    -- Çift gönderim (iki kez Kaydet, kopan bağlantı) tek kayıt üretir.
    CONSTRAINT uk_ledger_entries_request UNIQUE (created_by, request_id),
    -- İade seçilen satışları aşabildiği için yalnızca banka ödemesinde hesaba geçen sıfır olabilir.
    CONSTRAINT chk_ledger_entries_amount CHECK (amount > 0 OR (type = 'BANK_SETTLEMENT' AND amount >= 0)),
    CONSTRAINT chk_ledger_entries_commission CHECK (commission >= 0),
    CONSTRAINT chk_ledger_entries_refund CHECK (refund_deducted >= 0)
);

CREATE INDEX IF NOT EXISTS idx_ledger_entries_register_date ON ledger_entries (register_id, entry_date);
-- Kasaya giren aktarımlar bakiye hesabında bu sütundan aranır.
CREATE INDEX IF NOT EXISTS idx_ledger_entries_counter_register_date
    ON ledger_entries (counter_register_id, entry_date) WHERE counter_register_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_ledger_entries_date ON ledger_entries (entry_date);
CREATE INDEX IF NOT EXISTS idx_ledger_entries_settlement ON ledger_entries (settlement_id);
-- Gün geri açılırken kasa farkı bu sütundan bulunur.
CREATE INDEX IF NOT EXISTS idx_ledger_entries_closing
    ON ledger_entries (closing_id) WHERE closing_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_ledger_entries_pending_bank
    ON ledger_entries (bank_id) WHERE settlement_id IS NULL AND cancelled_at IS NULL;

CREATE TABLE IF NOT EXISTS ledger_history (
    id            BIGSERIAL PRIMARY KEY,
    subject_type  VARCHAR(20)  NOT NULL,
    subject_id    BIGINT       NOT NULL,
    action        VARCHAR(30)  NOT NULL,
    changed_by    VARCHAR(100) NOT NULL,
    changed_at    TIMESTAMP    NOT NULL,
    reason        VARCHAR(300),
    before_json   TEXT,
    after_json    TEXT
);

CREATE INDEX IF NOT EXISTS idx_ledger_history_subject
    ON ledger_history (subject_type, subject_id, changed_at);

INSERT INTO expense_categories (name)
VALUES ('Kira'), ('Maaş ve avans'), ('Fatura'), ('Nakliye'), ('Yemek'), ('Tedarikçi'), ('Müşteri iadesi'), ('Diğer')
ON CONFLICT (name) DO NOTHING;

INSERT INTO banks (name)
VALUES ('Ziraat Bankası'), ('İş Bankası')
ON CONFLICT (name) DO NOTHING;
