package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CheckRequest;
import com.warehouse.dto.ledger.CheckResultDto;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.CurrentUser;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.required;

/**
 * Kontrol işareti koyar ve kaldırır. Para değişmediği için gün kilidine bakılmaz ve kaydın
 * sürümü artmaz. Satırlar id sırasıyla kilitlenir; işaretlenen, ekranda görülen hâldir.
 */
@Service
public class EntryCheckService {

    private static final int MAX_ENTRIES = 500;
    private static final String NOT_ALLOWED =
            "Kontrol işareti için, seçtiğiniz bütün kayıtların mağazalarında yönetme yetkiniz olmalı.";

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;
    private final LedgerEntryLocks locks;
    private final LedgerEntryMapper mapper;

    public EntryCheckService(LedgerAccess access, LedgerClock clock, LedgerEntryRepository entryRepository,
                             LedgerEntryLocks locks, LedgerEntryMapper mapper) {
        this.access = access;
        this.clock = clock;
        this.entryRepository = entryRepository;
        this.locks = locks;
        this.mapper = mapper;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CheckResultDto check(CheckRequest request) {
        boolean checked = required(request.checked(), "İşaret");
        Map<Long, Long> versions = versionsById(request.entries());
        Specification<LedgerEntry> requested = LedgerSpecifications.withIds(versions.keySet());
        // Satırlar kilitten önce okunmaz: işlemde yüklenmiş kayıt eski hâliyle kalırdı.
        requireAll(versions, entryRepository.count(access.visibleEntries().and(requested)));
        entryRepository.lockByIds(versions.keySet());
        List<LedgerEntry> entries = entryRepository.findAll(access.visibleEntries().and(requested), Sort.by("id"));
        requireAll(versions, entries.size());
        LedgerEntryLocks.Facts facts = locks.factsFor(entries);
        if (!entries.stream().allMatch(entry -> locks.managesEveryBranch(entry, facts))) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION, NOT_ALLOWED);
        }

        List<LedgerEntry> updated = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        for (LedgerEntry entry : entries) {
            if (entry.getCancelledAt() != null || !entry.getVersion().equals(versions.get(entry.getId()))) {
                skipped.add(entry.getId());
            } else {
                mark(entry, checked);
                updated.add(entry);
            }
        }
        entryRepository.flush();
        return new CheckResultDto(mapper.toDtos(updated), skipped);
    }

    /** Zaten işaretli kayıtta ilk işaretleyen ve zamanı kalır. */
    private void mark(LedgerEntry entry, boolean checked) {
        if (checked && entry.getCheckedAt() == null) {
            entry.setCheckedAt(clock.now());
            entry.setCheckedBy(CurrentUser.usernameOrSystem());
        } else if (!checked) {
            entry.setCheckedAt(null);
            entry.setCheckedBy(null);
        }
    }

    /** Biri bile görünmüyorsa hepsi "bulunamadı" der; olmayan kayıtla aynı cevap. */
    private static void requireAll(Map<Long, Long> versions, long visible) {
        if (visible != versions.size()) {
            throw new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    private static Map<Long, Long> versionsById(List<CheckRequest.Line> lines) {
        required(lines, "Kayıtlar");
        if (lines.isEmpty() || lines.size() > MAX_ENTRIES) {
            throw invalid("Tek seferde 1 ile " + MAX_ENTRIES + " arasında kayıt işaretlenir. Seçimi düzeltin.");
        }
        Map<Long, Long> versions = new HashMap<>();
        for (CheckRequest.Line line : lines) {
            required(line, "Kayıt");
            if (versions.put(required(line.id(), "Kayıt"), required(line.version(), "Sürüm")) != null) {
                throw invalid("Aynı kayıt bir istekte iki kez gönderilemez. Sayfayı yenileyip tekrar deneyin.");
            }
        }
        return versions;
    }
}
