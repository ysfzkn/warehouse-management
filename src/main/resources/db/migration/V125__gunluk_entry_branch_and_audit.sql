-- Kart, havale ve hesap hareketlerinde kasa sorulmaz; mağazaları kendi satırlarında durur.
-- Kasası olan satırda branch_id boştur, mağazası kasasındandır. Eski satırlar değiştirilmez.
ALTER TABLE ledger_entries ADD COLUMN IF NOT EXISTS branch_id BIGINT REFERENCES branches (id);
ALTER TABLE ledger_entries ADD CONSTRAINT chk_ledger_entries_branch
    CHECK (branch_id IS NULL OR register_id IS NULL);
CREATE INDEX IF NOT EXISTS idx_ledger_entries_branch_date
    ON ledger_entries (branch_id, entry_date) WHERE branch_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_ledger_history_changed_at ON ledger_history (changed_at DESC, id DESC);

-- "İşlem kayıtları" önceki girişleri ve gün kapanışlarını da göstersin. after_json boş kalır:
-- kaydın ilk hâli okunurken sonraki değişikliğinden, hiç değişmediyse kendisinden bulunur.
-- Kasa farkı hareketleri yazılmaz, onları gün kapanışı anlatır.
INSERT INTO ledger_history (subject_type, subject_id, action, changed_by, changed_at)
SELECT 'ENTRY', e.id, 'CREATE', e.created_by, e.created_at
FROM ledger_entries e
WHERE e.type NOT IN ('COUNT_SURPLUS', 'COUNT_SHORTAGE')
ORDER BY e.id;

INSERT INTO ledger_history (subject_type, subject_id, action, changed_by, changed_at)
SELECT 'CLOSING', c.id, 'CLOSE', c.closed_by, c.closed_at
FROM day_closings c
ORDER BY c.id;
