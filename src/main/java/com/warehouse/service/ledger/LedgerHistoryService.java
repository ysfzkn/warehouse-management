package com.warehouse.service.ledger;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.entity.ledger.LedgerHistory;
import com.warehouse.repository.ledger.LedgerHistoryRepository;
import com.warehouse.util.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Günlük'te kimin neyi neye çevirdiğini yazar ve okur.
 *
 * <p>{@code before} ve {@code after} olduğu gibi JSON'a çevrilir: entity değil, yalnızca
 * gösterilecek alanları taşıyan bir record verin. Entity vermek lazy proxy'leri ve gizli
 * alanları geçmişe yazar.</p>
 */
@Service
@Transactional(readOnly = true)
public class LedgerHistoryService {

    public static final String ENTRY = "ENTRY";
    public static final String REGISTER = "REGISTER";
    public static final String CLOSING = "CLOSING";
    public static final String GRANT = "GRANT";

    public static final String CREATE = "CREATE";
    public static final String UPDATE = "UPDATE";
    public static final String REMOVE = "REMOVE";
    public static final String CANCEL = "CANCEL";
    public static final String CLOSE = "CLOSE";
    public static final String REOPEN = "REOPEN";
    public static final String MOVE = "MOVE";

    private final LedgerHistoryRepository historyRepository;
    private final LedgerClock clock;
    private final ObjectMapper objectMapper;

    public LedgerHistoryService(LedgerHistoryRepository historyRepository, LedgerClock clock,
                                ObjectMapper objectMapper) {
        this.historyRepository = historyRepository;
        this.clock = clock;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void record(String subjectType, Long subjectId, String action, String reason,
                       Object before, Object after) {
        LedgerHistory history = new LedgerHistory();
        history.setSubjectType(subjectType);
        history.setSubjectId(subjectId);
        history.setAction(action);
        history.setReason(reason);
        history.setChangedBy(CurrentUser.usernameOrSystem());
        history.setChangedAt(clock.now());
        history.setBeforeJson(toJson(before));
        history.setAfterJson(toJson(after));
        historyRepository.save(history);
    }

    /** Eskiden yeniye. */
    public List<LedgerHistoryDto> list(String subjectType, Long subjectId) {
        return historyRepository.findBySubjectTypeAndSubjectIdOrderByChangedAtAscIdAsc(subjectType, subjectId)
                .stream()
                .map(history -> new LedgerHistoryDto(history.getAction(), history.getChangedBy(),
                        history.getChangedAt(), history.getReason(),
                        fromJson(history.getBeforeJson()), fromJson(history.getAfterJson())))
                .toList();
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Geçmiş kaydı JSON'a çevrilemedi: " + value.getClass(), e);
        }
    }

    JsonNode fromJson(String json) {
        if (json == null) {
            return null;
        }
        try {
            // Varsayılan okuma ondalığı double yapar: tutar "3500.00" yerine "3500.0" görünür.
            return objectMapper.reader()
                    .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .without(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                    .readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Geçmiş kaydındaki JSON okunamadı", e);
        }
    }
}
