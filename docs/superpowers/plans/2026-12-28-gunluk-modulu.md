# Günlük Modülü Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mağazaların gelir, gider, kasa ve bankadan yatan parasını tek defterde tutan, mağaza bazlı yetkili Günlük modülünü eklemek.

**Architecture:** Bütün para hareketleri tek tabloda (`ledger_entries`) durur; banka ödemesi de bir satırdır ve kapattığı satışlar ona bağlanır. Kasa bakiyesi ve toplamlar saklanmaz, hareketlerden hesaplanır. Yetki her istekte serviste veritabanından okunur; frontend yalnızca sunucunun döndürdüğü `editable` ve `lockReason` alanlarını gösterir.

**Tech Stack:** Java 21, Spring Boot, JPA, Flyway, PostgreSQL (testte H2), React 18, react-router 6, Bootstrap 5, axios. Yeni kütüphane yok.

**Spec:** [docs/superpowers/specs/2026-12-28-gunluk-modulu-design.md](../specs/2026-12-28-gunluk-modulu-design.md). Görünüm: [ekran taslağı](../specs/2026-12-28-gunluk-modulu-taslak.html). Çelişkide belge geçerlidir.

## Global Constraints

- Kod adları İngilizce, kullanıcıya görünen metinler Türkçe ve "siz" dilinde. Fiziksel mağaza kodda `Branch`; `Store` kullanılmaz.
- Backend sınıfları mevcut katmanların `ledger` alt paketinde: `com.warehouse.{entity,enums,repository,service,dto,controller}.ledger`.
- Uçlar `/api/admin/gunluk` altında. Sayfalar `/gunluk` altında.
- Tutar `BigDecimal`, `NUMERIC(14,2)`; ikiden fazla ondalık reddedilir, yuvarlanmaz.
- "Bugün" yalnızca `LedgerClock.today()` ile alınır (Europe/Istanbul). İleri tarih reddedilir.
- Hareket silinmez. Her değişiklik `ledger_history` tablosuna yazılır.
- Görünmeyen mağazanın kaydı 404 döner; görünen ama yetkisi yetmeyen işlem 403 döner.
- Migration numarası V119; başlamadan `main` üzerinde aynı numara var mı bakılır.
- Renkler yalnızca `design-tokens.css` değişkenleriyle; açık tema; 390 px genişlikte sayfa yana kaymaz; her ekranda yükleniyor, dolu, boş ve hata hâli bulunur.
- Kodlamadan önce ilgili proje skill'i okunur: `java-code-quality`, `spring-boot-backend`, `secure-by-default`, `testing-discipline`, `frontend-ui-ux`.
- İş `feature/gunluk` dalında yapılır; her görev kendi commit'iyle biter.

## Review Focus

1. Tutar alanına `1250.50` yazılması: 1.250,50 ₺ olmalı, 125.050 ₺ olmamalı (Görev 8).
2. Kaydet'e iki kez basılması ya da bağlantı koptuğu için yeniden gönderme: tek kayıt oluşmalı (Görev 3).
3. Ekran gece yarısından sonra açık kalması: kayıt sessizce yanlış güne yazılmamalı, "Kayıt girer" yetkili kişi sebebi görmeli (Görev 3).
4. Aramada Türkçe büyük/küçük harf: "ışık" araması "IŞIK faturası" kaydını bulmalı (Görev 7).
5. Bankası ya da gider türü sonradan pasife alınmış eski kaydın düzeltilmesi: kayıt kaydedilebilmeli, ama yeni kayıtta pasif olan seçilememeli (Görev 4).

## Dosya haritası

| Dosya | Sorumluluk |
|---|---|
| `src/main/resources/db/migration/V119__gunluk_ledger.sql` | Bütün tablolar, kısıtlar, başlangıç verisi |
| `service/ledger/LedgerAccess.java` | Kim hangi mağazada ne yapabilir |
| `service/ledger/LedgerSetupService.java` | Mağaza, kasa, banka, gider türü, yetki tanımları |
| `service/ledger/CashBalanceService.java` | Kasa bakiyesi, eksiye düşme denetimi, kilit |
| `service/ledger/LedgerEntryService.java` | Hareket ekleme, düzeltme, iptal |
| `service/ledger/DayClosingService.java` | Gün kapatma ve açma |
| `service/ledger/SettlementService.java` | Banka ödemesi işleme ve geri alma |
| `service/ledger/LedgerQueryService.java` | Gün görünümü, liste, toplamlar |
| `service/ledger/LedgerHistoryService.java` | Geçmiş yazma ve okuma |
| `frontend/src/pages/gunluk/*` | Beş sayfa ve ortak çerçeve |
| `frontend/src/components/gunluk/*` | Pencereler ve satırlar |
| `frontend/src/utils/ledgerAmount.js`, `ledgerApi.js` | Tutar okuma, HTTP çağrıları |

Testler `src/test/java/com/warehouse/ledger/` altında; ortak kurulum `LedgerTestBase` (`@SpringBootTest`, `@ActiveProfiles("test")`, `@Transactional`, `@MockBean LedgerClock`, `TODAY = 2026-12-28`, `login(username, role)`, `branch(name)`, `register(branch, openingCash)` (açılış tarihi 2026-12-01), `grant(username, branch, level)`).

---

### Task 1: Şema, rol ve mağaza yetkisi

**Files:**
- Create: `V119__gunluk_ledger.sql`; `entity/ledger/{Branch,CashRegister,Bank,ExpenseCategory,BranchGrant,LedgerEntry,DayClosing,LedgerHistory}.java`; aynı adlı `repository/ledger/*Repository.java`; `enums/ledger/{LedgerEntryType,LedgerPaymentMethod,LedgerLevel}.java`; `service/ledger/{LedgerAccess,LedgerClock}.java`
- Modify: `entity/UserRole.java`, `enums/RoleName.java`, `security/JwtAuthenticationFilter.java` (`ALLOWED_ROLES`), `constants/ApiPaths.java`, `security/SecurityConfig.java` (`ADMIN_ANY` kuralından önce), `exception/ErrorCode.java`, `service/impl/UserServiceImpl.java`
- Test: `ledger/LedgerTestBase.java`, `ledger/LedgerAccessTest.java`, `security/LedgerRoleTokenTest.java`

**Interfaces:**
- Produces:
  - `enum LedgerEntryType { SALE, EXPENSE, BANK_DEPOSIT, CASH_IN, CASH_OUT, REGISTER_TRANSFER, OPENING_RECEIVABLE, BANK_SETTLEMENT, COUNT_SURPLUS, COUNT_SHORTAGE }`
  - `enum LedgerPaymentMethod { CASH, CARD, TRANSFER }`, `enum LedgerLevel { VIEW, RECORD, MANAGE }` (sıra önemlidir; "Erişim yok" = satır yok)
  - `LedgerAccess`: `boolean isAdmin()`, `Set<Long> visibleBranchIds()`, `Optional<LedgerLevel> levelFor(Long branchId)`, `void require(Long branchId, LedgerLevel min)`, `void requireAdmin()`, `boolean hasAnyAccess()`
  - `LedgerClock`: `LocalDate today()`, `LocalDateTime now()`
  - `ApiPaths.ADMIN_LEDGER = API_ADMIN_BASE + "/gunluk/**"`
  - ErrorCode: `LEDGER_DAY_LOCKED("LEDGER_001", 409)`, `LEDGER_CASH_NEGATIVE("LEDGER_002", 409)`, `LEDGER_ALREADY_SETTLED("LEDGER_003", 409)`, `LEDGER_STALE("LEDGER_004", 409)`

Tablolar (hepsi `BIGSERIAL` id):
- `branches(name UNIQUE, active)`; `cash_registers(branch_id, name, opening_cash, opening_date, active, version, UNIQUE(branch_id,name))`; `banks(name UNIQUE, active)`; `expense_categories(name UNIQUE, active)`
- `branch_grants(user_id REFERENCES users ON DELETE CASCADE, branch_id, level, UNIQUE(user_id,branch_id))`
- `ledger_entries(type, method, entry_date, amount, register_id, counter_register_id, bank_id, category_id, description VARCHAR(300), search_text, settlement_id → ledger_entries, commission, refund_deducted, closing_id → day_closings, request_id UUID, created_by VARCHAR(100), created_at, updated_at, cancelled_at, cancelled_by, cancel_reason VARCHAR(300), version)`; `UNIQUE(created_by, request_id)`; indeksler: `(register_id, entry_date)`, `(entry_date)`, `(settlement_id)`, `(bank_id) WHERE settlement_id IS NULL AND cancelled_at IS NULL`
- CHECK: `amount > 0 OR (type='BANK_SETTLEMENT' AND amount >= 0)`; `commission >= 0`; `refund_deducted >= 0`
- `day_closings(register_id, closing_date, expected, counted CHECK >= 0, closed_by, closed_at, reopened_by, reopened_at, reopen_reason)`; `UNIQUE(register_id, closing_date) WHERE reopened_at IS NULL`
- `ledger_history(subject_type, subject_id, action, changed_by, changed_at, reason, before_json TEXT, after_json TEXT)`, indeks `(subject_type, subject_id, changed_at)`
- Başlangıç verisi: gider türleri Kira, Maaş ve avans, Fatura, Nakliye, Yemek, Tedarikçi, Müşteri iadesi, Diğer; bankalar Ziraat Bankası, İş Bankası.

- [ ] **Step 1: Kırılan testleri yaz**

```java
// LedgerAccessTest
@Test void adminSeesEveryBranch()               // login("admin","ADMIN"): visibleBranchIds() iki mağazayı da içerir, require(b, MANAGE) geçer
@Test void staffSeesOnlyGrantedBranch() {
    grant("ayse", merkez, RECORD); login("ayse", "FINANCE");
    assertThat(access.visibleBranchIds()).containsExactly(merkez.getId());
    assertThatThrownBy(() -> access.require(merkez.getId(), MANAGE)).extracting("errorCode").isEqualTo(UNAUTHORIZED_ACTION);
    assertThatThrownBy(() -> access.require(sube.getId(), VIEW)).extracting("errorCode").isEqualTo(RESOURCE_NOT_FOUND);
}
@Test void revokedGrantTakesEffectImmediately() // grant silinince aynı oturumda visibleBranchIds() boş
@Test void deletingUserRemovesGrants()          // userService.deleteUser sonrası branch_grants satırı 0

// LedgerRoleTokenTest: gerçek JWT ile, @WithMockUser ile değil (filtredeki rol listesini de sınar)
@Test void financeTokenReachesLedgerButNotStock() // /api/admin/gunluk/yok → 404, /api/admin/stocks → 403
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest='Ledger*Test'` → derleme hatası.
- [ ] **Step 3: Migration, entity, repository, enum ve erişim sınıfını yaz.** `RoleName` ve `UserRole` listesine `FINANCE` eklenir. `ADMIN_LEDGER` için `hasAnyRole("ADMIN","STOCK_IN","STOCK_OUT","FINANCE")`. `BranchGrant.userId` düz kolon olsun; `UserServiceImpl.deleteUser` önce `BranchGrantRepository.deleteByUserId(Long)` çağırır (H2 şemasında CASCADE yoktur).
- [ ] **Step 4: Geçtiğini gör.** `mvn -q test -Dtest='Ledger*Test,FlywayMigrationVersionTest,DirectoryAccessSecurityTest'` → PASS.
- [ ] **Step 5: Migration'ı gerçek PostgreSQL'de doğrula.** `docker run --rm -d --name gunluk-pg -e POSTGRES_USER=warehouse_user -e POSTGRES_PASSWORD=secret123 -e POSTGRES_DB=warehouse_db -p 55432:5432 pgvector/pgvector:pg17`; ardından `SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:55432/warehouse_db mvn spring-boot:run -Dspring-boot.run.profiles=dev`. Beklenen: V119 uygulanır, `ddl-auto=validate` hata vermez, uygulama açılır. Kapsayıcı Görev 13'e kadar kalabilir.
- [ ] **Step 6: Commit** `Günlük: şema, FINANCE rolü ve mağaza yetkisi`

---

### Task 2: Mağaza, kasa, banka, gider türü ve yetki tanımları

**Files:**
- Create: `service/ledger/{LedgerSetupService,LedgerHistoryService}.java`, `controller/ledger/LedgerSetupController.java`, `dto/ledger/{LedgerMeDto,LedgerSetupDto,BranchDto,RegisterDto,NamedItemDto,GrantDto,NamedItemRequest,RegisterRequest,GrantRequest}.java`
- Test: `ledger/LedgerSetupServiceTest.java`

**Interfaces:**
- Consumes: `LedgerAccess`, `LedgerClock`
- Produces:
  - `GET /me` → `LedgerMeDto(boolean admin, boolean hasAccess, Map<Long, LedgerLevel> levels)`
  - `GET /setup` → `LedgerSetupDto(List<BranchDto> branches, List<NamedItemDto> banks, List<NamedItemDto> categories)`; `BranchDto(id, name, active, level, List<RegisterDto> registers)`; `RegisterDto(id, branchId, name, openingCash, openingDate, active, openingEditable, version)`
  - `POST|PUT /branches[/{id}]`, `/registers[/{id}]`, `/banks[/{id}]`, `/categories[/{id}]`; `GET /grants` → `List<GrantDto(userId, username, Map<Long, LedgerLevel> levels)>`; `PUT /grants` ← `GrantRequest(userId, branchId, LedgerLevel level)` (`null` = erişimi kaldır)
  - `LedgerHistoryService.record(String subjectType, Long subjectId, String action, String reason, Object before, Object after)` ve `List<LedgerHistoryDto> list(String subjectType, Long subjectId)`; `subjectType`: `ENTRY`, `REGISTER`, `CLOSING`, `GRANT`

- [ ] **Step 1: Kırılan testleri yaz**

```java
@Test void setupReturnsOnlyVisibleBranches()
@Test void branchManagerCanAddRegisterButNotEditIt()      // createRegister geçer; updateRegister → UNAUTHORIZED_ACTION
@Test void onlyAdminCreatesBranchBankCategoryAndGrants()  // MANAGE yetkili kişi dördünde de UNAUTHORIZED_ACTION
@Test void openingCashEditIsRecorded()                    // 3500 → 4000: history'de before 3500, after 4000
@Test void openingCashIsFixedAfterFirstClosing()          // DayClosing varken openingCash değişimi INVALID_VALUE; ad değişimi geçer
@Test void openingDateCannotMoveAfterFirstEntry()         // 20 Aralık'ta hareket varken openingDate=22 Aralık → INVALID_VALUE
@Test void registerWithCashCannotBeDeactivated()          // bakiye 3500 → INVALID_VALUE, bakiye 0 → geçer
@Test void duplicateBranchNameIsRejected()                // DUPLICATE_KEY
@Test void grantsListExcludesAdmins()
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest=LedgerSetupServiceTest` → derleme hatası.
- [ ] **Step 3: Servis, controller ve DTO'ları yaz.** Kasa bakiyesi bu görevde açılış nakdinden okunur; Görev 3'te `CashBalanceService.balance` ile değiştirilir. Yeniden açılmış kapanış da "ilk kapanış" sayılır. Silme ucu yoktur, yalnızca `active`.
- [ ] **Step 4: Geçtiğini gör.** Aynı komut → PASS.
- [ ] **Step 5: Commit** `Günlük: mağaza, kasa, banka ve yetki tanımları`

---

### Task 3: Hareket ekleme ve kasa bakiyesi

**Files:**
- Create: `service/ledger/{CashBalanceService,LedgerEntryService}.java`, `controller/ledger/LedgerEntryController.java`, `dto/ledger/{LedgerEntryRequest,LedgerEntryDto}.java`
- Modify: `service/ledger/LedgerSetupService.java`
- Test: `ledger/{CashBalanceServiceTest,LedgerEntryCreateTest,LedgerIdempotencyTest}.java`

**Interfaces:**
- Produces:
  - `LedgerEntryRequest(UUID requestId, LedgerEntryType type, LocalDate date, BigDecimal amount, LedgerPaymentMethod method, Long registerId, Long counterRegisterId, Long bankId, Long categoryId, String description, Long version)`
  - `LedgerEntryDto(id, type, method, date, createdAt, amount, branchId, branchName, registerId, registerName, counterRegisterId, counterRegisterName, bankId, bankName, categoryId, categoryName, description, settled, settlementId, commission, refundDeducted, createdBy, cancelledAt, cancelledBy, cancelReason, editable, lockReason, version)`
  - `POST /entries` → `LedgerEntryDto`; `LedgerEntryService.create(LedgerEntryRequest)`
  - `CashBalanceService`: `void lock(Long... registerIds)` (kasa satırlarını id sırasıyla `PESSIMISTIC_WRITE`), `BigDecimal balance(Long registerId, LocalDate date)` (gün sonu), `Optional<LocalDate> lockedThrough(Long registerId)`, `void assertUnlocked(Long registerId, LocalDate date)`, `void assertNeverNegative(Long registerId, LocalDate from)`

Kasa etkisi: `+` nakit SALE, CASH_IN, COUNT_SURPLUS, REGISTER_TRANSFER (karşı kasa); `−` nakit EXPENSE, BANK_DEPOSIT, CASH_OUT, COUNT_SHORTAGE, REGISTER_TRANSFER (çıkış kasası). İptal edilenler sayılmaz.

Türe göre zorunlu alanlar (fazlası `INVALID_VALUE`):

| Tür | Kasa | Banka | Diğer | En az yetki |
|---|---|---|---|---|
| SALE | evet | CARD/TRANSFER ise | method | RECORD |
| EXPENSE | evet | CARD/TRANSFER ise | method, categoryId | RECORD |
| BANK_DEPOSIT | evet | evet | | RECORD |
| CASH_IN, CASH_OUT | evet | | description | RECORD |
| REGISTER_TRANSFER | evet | | farklı counterRegisterId | iki mağazada RECORD |
| OPENING_RECEIVABLE | | evet | | yönetici |
| diğerleri | bu uçtan girilemez | | | |

- [ ] **Step 1: Kırılan testleri yaz**

```java
// CashBalanceServiceTest
@Test void cashExampleFromSpec()      // açılış 1000, nakit satış 500, nakit gider 200, bankaya 300 → 1000.00
@Test void cardAndTransferDoNotTouchCash()
@Test void transferMovesBetweenRegisters()  // 400: A −400, B +400
@Test void backdatedExpenseThatBreaksALaterDayIsRejected() {
    // açılış 1000; 27 Aralık'ta bankaya 900; 20 Aralık'a 200 nakit gider → LEDGER_CASH_NEGATIVE
    // mesaj "27.12.2026" ve o günün son nakit çıkışının açıklamasını içerir
}
// LedgerEntryCreateTest
@ParameterizedTest void missingOrExtraFieldsAreRejected() // tablodaki her satır için bir eksik, bir fazla alan
@Test void amountMustBePositiveWithTwoDecimals()          // 0, −5, 1.005 → INVALID_VALUE
@Test void futureDateAndDateBeforeOpeningAreRejected()    // 29 Aralık; 30 Kasım
@Test void recorderCannotWriteToYesterday()               // RECORD, 27 Aralık → UNAUTHORIZED_ACTION, "Geçmiş güne yalnızca yönetme yetkisi olan kişi kayıt girebilir."; MANAGE → geçer
@Test void inactiveBankCategoryRegisterOrBranchCannotBeUsed()
@Test void otherBranchRegisterLooksMissing()              // RESOURCE_NOT_FOUND
@Test void createdByIsCopiedAsText()
// LedgerIdempotencyTest (@Transactional değil, iki iş parçacığı)
@Test void sameRequestIdCreatesOneEntry()                 // ikisi de aynı id'yi döndürür, tabloda 1 satır
@Test void concurrentCashOutCannotOverdraw()              // bakiye 1000, eşzamanlı iki 700 → biri LEDGER_CASH_NEGATIVE
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest='CashBalance*,LedgerEntryCreate*,LedgerIdempotency*'`
- [ ] **Step 3: Servisleri yaz.** Kasaya dokunan her yazma sırası: yetki → `lock` → `requestId` var mı → `assertUnlocked` → kaydet → `assertNeverNegative(registerId, date)`. Bakiye günlük net toplamlar üzerinden yürütülür. Kasasız OPENING_RECEIVABLE tekrarı benzersiz kısıttan yakalanır. `search_text = TurkishText.normalizeForSearch(description, categoryName, createdBy)`.
- [ ] **Step 4: Geçtiğini gör.** `mvn -q test -Dtest='CashBalance*,Ledger*'` → PASS.
- [ ] **Step 5: Commit** `Günlük: hareket ekleme ve kasa bakiyesi`

---

### Task 4: Düzeltme, iptal ve geçmiş

**Files:**
- Modify: `service/ledger/LedgerEntryService.java`, `controller/ledger/LedgerEntryController.java`
- Create: `dto/ledger/{CancelRequest,LedgerHistoryDto}.java`
- Test: `ledger/LedgerEntryEditTest.java`

**Interfaces:**
- Produces: `PUT /entries/{id}` ← `LedgerEntryRequest`; `POST /entries/{id}/cancel` ← `CancelRequest(String reason, Long version)`; `GET /entries/{id}/history` → `List<LedgerHistoryDto(action, changedBy, changedAt, reason, before, after)>`; `Optional<String> LedgerEntryService.lockReason(LedgerEntry)` (`editable = lockReason.isEmpty()`)

Kilit sebepleri ve metinleri, bu sırayla:
1. İptal edilmiş: "Bu kayıt iptal edilmiş."
2. Kart satışı ya da devreden alacak bankadan yatmış: "Bu satışın parası bankadan yatmış. Önce banka ödemesini geri alın."
3. Kasa günü kapalı: "Bu kasanın günü kapalı. Önce günü yeniden açın."
4. BANK_SETTLEMENT, COUNT_*: "Bu kayıt buradan değiştirilemez."
5. Yetki: "Bu kaydı düzeltme yetkiniz yok." (RECORD yalnızca bugün kendi girdiği ve bugünün tarihini taşıyan kaydı düzeltir; aktarımda iki mağaza da denetlenir.)

- [ ] **Step 1: Kırılan testleri yaz**

```java
@Test void editWritesBeforeAndAfter()             // 100 → 150: geçmişte before.amount 100.00, after.amount 150.00, changedBy
@Test void cancelRequiresReasonAndKeepsRow()      // boş sebep REQUIRED_FIELD_MISSING; sonra satır durur, bakiyeden çıkar
@Test void recorderEditsOnlyOwnEntryOfToday()     // başkasının, dünkü → UNAUTHORIZED_ACTION; kendi bugünkü → geçer
@Test void managerEditsAnyonesUnlockedEntry()
@Test void staleVersionIsRejected()               // LEDGER_STALE, "Bu kayıt siz açtıktan sonra değişti. Yenileyip tekrar deneyin."
@Test void movingEntryToAnotherRegisterChecksBothRegisters()  // eski kasa eksiye düşüyorsa reddedilir
@Test void cancellingSaleThatFundedADepositIsRejected()       // LEDGER_CASH_NEGATIVE
@Test void entryWithDeactivatedBankOrCategoryCanStillBeSaved()// aynı pasif değer korunur; başka pasif değere geçiş INVALID_VALUE
@Test void typeCannotChange()
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest=LedgerEntryEditTest`
- [ ] **Step 3: Yaz.** Eski ve yeni kasa birlikte kilitlenir; satış satırı da `PESSIMISTIC_WRITE` ile okunup yatma durumu kilitten sonra denetlenir. Eksiye düşme denetimi iki kasada, eski ve yeni tarihin erken olanından başlar.
- [ ] **Step 4: Geçtiğini gör.** `mvn -q test -Dtest='Ledger*,CashBalance*'` → PASS.
- [ ] **Step 5: Commit** `Günlük: düzeltme, iptal ve değişiklik geçmişi`

---

### Task 5: Gün kapatma ve açma

**Files:**
- Create: `service/ledger/DayClosingService.java`, `controller/ledger/DayClosingController.java`, `dto/ledger/{DayClosingRequest,DayClosingDto}.java`
- Test: `ledger/DayClosingServiceTest.java`

**Interfaces:**
- Produces: `POST /closings` ← `DayClosingRequest(Long registerId, LocalDate date, BigDecimal counted, BigDecimal expected)`; `POST /closings/{id}/reopen` ← `CancelRequest` (`version` kullanılmaz); `DayClosingDto(id, registerId, date, expected, counted, difference, closedBy, closedAt, reopenable)`

- [ ] **Step 1: Kırılan testleri yaz**

```java
@Test void shortageCarriesIntoNextDay()     // beklenen 1000, sayılan 950: COUNT_SHORTAGE 50; ertesi gün bakiye 950
@Test void surplusIsRecorded()              // 1200 → COUNT_SURPLUS 200
@Test void exactCountCreatesNoDifferenceEntry()
@Test void closingLocksThatDayAndEarlier()  // 27'yi kapat: 26 ve 27'ye ekleme, düzeltme, iptal LEDGER_DAY_LOCKED; 28'e ekleme geçer
@Test void transferIsBlockedWhenEitherRegisterIsLocked()
@Test void cannotCloseOnOrBeforeLatestClosingOrInFuture()
@Test void onlyLatestClosingCanBeReopened() // sebep zorunlu; açınca fark kaydı iptal olur, geçmişe yazılır
@Test void reopenThatMakesLaterDayNegativeIsRejected()
    // 1000 beklenen, 1200 sayıldı, ertesi gün 1200 bankaya → LEDGER_CASH_NEGATIVE, mesajda ertesi günün tarihi
@Test void closingOldDayWithShortageChecksLaterDays()
@Test void requiresManage()
@Test void changedExpectedAmountIsRejected() // istemcinin gördüğü expected ile hesaplanan farklıysa LEDGER_STALE
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest=DayClosingServiceTest`
- [ ] **Step 3: Yaz.** Kasa kilitlenir, beklenen yeniden hesaplanır, fark hareketi `closing_id` ile yazılır.
- [ ] **Step 4: Geçtiğini gör.** Aynı komut → PASS.
- [ ] **Step 5: Commit** `Günlük: gün sonu sayımı ve kilit`

---

### Task 6: Banka ödemesi

**Files:**
- Create: `service/ledger/SettlementService.java`, `controller/ledger/SettlementController.java`, `dto/ledger/{SettlementRequest,SettlementDto,PendingBankDto}.java`
- Test: `ledger/{SettlementServiceTest,SettlementConcurrencyTest}.java`

**Interfaces:**
- Produces:
  - `GET /pending` → `List<PendingBankDto(bankId, bankName, BigDecimal total, List<LedgerEntryDto> entries)>` (bekleyen CARD satışları; yöneticiye ayrıca OPENING_RECEIVABLE)
  - `POST /settlements` ← `SettlementRequest(UUID requestId, Long bankId, LocalDate date, BigDecimal netAmount, BigDecimal refundDeducted, List<Long> entryIds)`
  - `GET /settlements/{id}` → `SettlementDto(LedgerEntryDto entry, BigDecimal gross, List<LedgerEntryDto> sales, boolean cancellable)`; `POST /settlements/{id}/cancel` ← `CancelRequest`

- [ ] **Step 1: Kırılan testleri yaz**

```java
@Test void settlementExampleFromSpec() {
    // karttan 10000, yatan 9800 → commission 200.00, bekleyen 0; geri alınca commission toplamdan çıkar, bekleyen 10000
}
@Test void refundIsNotCommission()             // satış 10000, yatan 7850, iade 2000 → kesinti 150.00
@Test void netMayBeZeroButCommissionNotNegative() // net 0, iade 10000 geçer; net 10001 → INVALID_VALUE
@Test void dateRules()                         // en yeni satıştan önce ve gelecek reddedilir
@Test void rejectsMixedBanksCashSalesCancelledAndDuplicates() // başka banka, nakit satış, iptal kayıt, boş liste, yinelenen id
@Test void salesFromClosedDaysCanBeSettled()
@Test void requiresManageInEveryBranch()       // A'da MANAGE, B'de VIEW → UNAUTHORIZED_ACTION
@Test void openingReceivableIsAdminOnlyAndNotASale()
@Test void detailIsHiddenWithoutAllBranches()  // yalnızca A'yı gören → RESOURCE_NOT_FOUND, ama kendi satışı settled=true
// SettlementConcurrencyTest (@Transactional değil)
@Test void oneSaleCannotEnterTwoSettlements()  // eşzamanlı iki istek: biri geçer, diğeri LEDGER_ALREADY_SETTLED
@Test void saleCannotBeEditedWhileBeingSettled() // ya düzeltme ya ödeme kazanır; brüt her durumda satış tutarına eşit
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest='Settlement*'`
- [ ] **Step 3: Yaz.** Satışlar id sırasıyla `PESSIMISTIC_WRITE` ile okunur. `amount = net`, `commission = brüt − net − iade`. Geri almada satışların `settlement_id` değeri boşaltılır, ödeme satırı iptal olur; hangi satışların bağlı olduğu geçmişin `before` değerinde kalır.
- [ ] **Step 4: Geçtiğini gör.** `mvn -q test -Dtest='Settlement*,Ledger*'` → PASS.
- [ ] **Step 5: Commit** `Günlük: banka ödemesi ve geri alma`

---

### Task 7: Gün görünümü, liste ve toplamlar

**Files:**
- Create: `service/ledger/LedgerQueryService.java`, `repository/ledger/LedgerSpecifications.java`, `controller/ledger/LedgerQueryController.java`, `dto/ledger/{DayViewDto,LedgerTotalsDto,LedgerFilter,ExpenseSummaryDto}.java`
- Test: `ledger/LedgerQueryServiceTest.java`

**Interfaces:**
- Produces:
  - `LedgerTotalsDto(sales, cashSales, cardSales, transferSales, expenses, commission, net, settled)`; `expenses` komisyonu içerir, `net = sales − expenses`, `settled` = bankadan yatan net
  - `GET /day?date&branchId` → `DayViewDto(date, LedgerTotalsDto totals, List<LedgerEntryDto> income, expenses, transfers, List<RegisterDayDto(registerId, registerName, branchName, balance, closing, closable)> registers)`; `transfers` = banka ödemesi, bankaya yatırma, para koyma/alma, aktarım, kasa farkı
  - `GET /entries?from&to&branchId&registerId&type&method&bankId&categoryId&createdBy&q&includeCancelled&page&size` → `PagedResponse<LedgerEntryDto>`, `metadata.totals` = `LedgerTotalsDto`
  - `GET /expenses/summary?from&to&branchId` → `ExpenseSummaryDto(BigDecimal total, List<Line(categoryId, name, amount)>)`, büyükten küçüğe; komisyon "Banka kesintisi" satırıdır (`categoryId = null`)
  - `LedgerSpecifications.visibleTo(Set<Long> branchIds, boolean admin)` ve `matching(LedgerFilter)`

Görünürlük: kasalı hareket, kasalarından birinin mağazası görünüyorsa; banka ödemesi, bağlı **bütün** satışları görünüyorsa; OPENING_RECEIVABLE yalnızca yöneticiye. Aktarımda görünmeyen karşı kasanın adı "Başka mağaza" döner. Mağaza filtresi varken banka ödemesi ve komisyon yer almaz.

- [ ] **Step 1: Kırılan testleri yaz**

```java
@Test void commissionCountsOnceAsExpense()        // 10000/9800: sales 10000, expenses 200, net 9800, settled 9800
@Test void bankMovementsNeverChangeSales()        // yatırma, aktarım, para koyma, devreden alacak: sales aynı
@Test void branchFilterDropsCommission()
@Test void otherBranchNeverLeaksIntoListTotalsOrSummary() // B'de 5000 satış; A yetkilisinin list, totals, day, summary sonuçlarında yok
@Test void commissionOfPartlyVisibleSettlementIsHidden()
@Test void totalsCoverWholeFilterNotPage()        // 3 satış, size=1: totals.sales üçünün toplamı
@Test void cancelledAreExcludedFromTotalsAndHiddenByDefault()
@Test void turkishSearchIgnoresCase()             // "ışık" → "IŞIK faturası"
@ParameterizedTest void eachFilterNarrowsTheList()
@Test void daySortsNewestFirstAndReportsRegisterBalances()
@Test void hiddenCounterRegisterNameIsMasked()
```

- [ ] **Step 2: Kırıldığını gör.** `mvn -q test -Dtest=LedgerQueryServiceTest`
- [ ] **Step 3: Yaz.** Liste ve toplam aynı specification'ı kullanır; toplam veritabanında gruplanır. İlişkiler toplu çekilir, satır başına sorgu atılmaz. Sayfa sınırı `PageLimits`; arama `TurkishText.searchPattern`.
- [ ] **Step 4: Bütün backend testlerini çalıştır.** `mvn -B clean test` → BUILD SUCCESS.
- [ ] **Step 5: Commit** `Günlük: gün görünümü, liste ve toplamlar`

---

### Task 8: Frontend çerçevesi, rol ve ortak yardımcılar

**Files:**
- Create: `frontend/src/utils/{ledgerAmount,ledgerApi}.js`, `frontend/src/hooks/useLedgerSetup.js`, `frontend/src/pages/gunluk/{GunlukLayout.js,gunluk.css}`
- Modify: `App.js`, `components/{WorkspaceContext,Navbar}.js`, `layouts/AdminLayout.js`, `pages/AdminSettings.js`
- Test: `utils/__tests__/ledgerAmount.test.js`, `components/__tests__/WorkspaceContext.test.js`

**Interfaces:**
- Produces:
  - `parseAmount(text) → number | null`, `settlementPreview(gross, net, refund) → { commission, rate } | null` (hesap kuruş cinsinden tam sayıyla)
  - `ledgerApi`: `me, setup, day, entries, createEntry, updateEntry, cancelEntry, entryHistory, closeDay, reopenDay, pending, settle, settlement, cancelSettlement, expenseSummary, saveBranch, saveRegister, saveBank, saveCategory, grants, saveGrant`; `errorMessage(err)` backend `message` alanını döndürür
  - `useLedgerSetup() → { me, setup, loading, error, reload }` (`GunlukLayout` içinde sağlanır)
  - `WorkspaceContext`: çalışma alanı `'GUNLUK'`, `isGunluk`, `canLedger`, `available: string[]`; `/gunluk` öneki `GUNLUK`

- [ ] **Step 1: Kırılan testleri yaz**

```js
test.each([
  ['1.250,50', 1250.5], ['1250,5', 1250.5], ['1250.50', 1250.5], ['1.250', 1250],
  ['1.250.000', 1250000], ['0,01', 0.01], [' 45 ', 45],
  ['', null], ['abc', null], ['-5', null], ['1,2,3', null], ['1.25.0', null], ['10,005', null],
])('parseAmount(%s)', (t, n) => expect(parseAmount(t)).toBe(n));
test('kesinti', () => expect(settlementPreview(10000, 9800, 0)).toEqual({ commission: 200, rate: 2 }));
test('yatan satıştan fazlaysa null', () => expect(settlementPreview(100, 101, 0)).toBeNull());
// WorkspaceContext (ledgerApi jest.mock ile değiştirilir; axios jest'te doğrudan yüklenmez)
test('FINANCE yalnızca Günlük alanını görür');            // available = ['GUNLUK']
test('Günlük yetkisi olan STOCK_IN iki alan arasında geçer'); // ['WMS','GUNLUK']
test('yetkisi olmayan STOCK_IN Depo alanında kalır');     // ['WMS']
test('ADMIN üç alanı görür');
```

- [ ] **Step 2: Kırıldığını gör.** `cd frontend && CI=true npm test -- --watchAll=false`
- [ ] **Step 3: Yaz.** `parseAmount`: virgül varsa noktalar binlik; tek noktadan sonra 1-2 hane varsa ondalık; nokta grupları üçer haneliyse binlik; gerisi `null`.
- [ ] **Step 4: Rol ve yönlendirme.** `FINANCE` için ana sayfa ve yetkisiz sayfalar `/gunluk` adresine döner (`App.js` içindeki `/stock` dönüşleri tek `homeFor(role)` yardımcısına alınır). Üst menüde alan düğmeleri `available` listesinden çizilir. `FINANCE` için Cezeri penceresi, stok bağlantıları ve `/api/admin/stream` bağlantısı açılmaz. `AdminSettings` rol seçimine "Günlük Kullanıcısı" ve açıklaması eklenir: "Yalnızca Günlük ekranlarını görür. Mağaza yetkisini Günlük → Mağazalar ve yetkiler ekranından verin." Bildirim okuma/etiket kodundaki `WMS ? ECOM : WMS` ikilileri `GUNLUK` alanında istek atmayacak biçimde düzeltilir.
- [ ] **Step 5: `GunlukLayout`.** Alt menü: Bugün `/gunluk`, Banka takibi `/gunluk/bankalar`, Giderler `/gunluk/giderler`, Tüm hareketler `/gunluk/hareketler`, Mağazalar ve yetkiler `/gunluk/magazalar` (yalnızca yönetici ve MANAGE). Yetkisi hiç olmayana: "Size henüz bir mağaza yetkisi verilmemiş. Yöneticinizden isteyin."
- [ ] **Step 6: Geçtiğini gör.** `CI=true npm test -- --watchAll=false && npm run lint && CI=false npm run build` → hatasız.
- [ ] **Step 7: Commit** `Günlük: arayüz çerçevesi ve Günlük Kullanıcısı rolü`

---

### Task 9: Mağazalar ve yetkiler ekranı

**Files:**
- Create: `pages/gunluk/SetupPage.js`, `components/gunluk/{LedgerModal,GrantTable,NameListEditor,RegisterModal}.js`
- Test: `components/gunluk/__tests__/GrantTable.test.js`

**Interfaces:**
- Produces: `LedgerModal({ title, onClose, onSubmit, submitLabel, busy, error, children })`: odağı içeride tutar, `Esc` kapatır, `busy` iken düğme kilitli, hata alanı `role="alert"`. Sonraki bütün pencereler bunu kullanır.

- [ ] **Step 1: Kırılan testi yaz:** "Erişim yok" seçilince `saveGrant({ userId, branchId, level: null })` çağrılır; istek hata verirse seçim eski değerine döner ve sebep görünür.
- [ ] **Step 2: Kırıldığını gör.** `CI=true npm test -- --watchAll=false GrantTable`
- [ ] **Step 3: Yaz.** Mağaza kartları ve kasaları, banka ve gider türü listeleri, kişi × mağaza yetki tablosu (Erişim yok, Görür, Kayıt girer, Yönetir) ve seviye açıklamaları. MANAGE kişi yalnızca kendi mağazalarını ve "Kasa ekle" düğmesini görür. İlk kurulumda boş ekran "Mağaza ekle" ile başlar. Yöneticiye banka satırında "Devreden alacak ekle" (OPENING_RECEIVABLE: tutar, tarih, açıklama).
- [ ] **Step 4: Geçtiğini gör**, lint temiz.
- [ ] **Step 5: Commit** `Günlük: mağaza ve yetki ekranı`

---

### Task 10: Bugün ekranı ve kayıt pencereleri

**Files:**
- Create: `pages/gunluk/DayPage.js`, `components/gunluk/{EntryModal,CashMoveModal,CloseDayModal,EntryRow,EntryHistory,PaymentSplitBar,RegisterPanel}.js`
- Test: `components/gunluk/__tests__/{EntryModal,CloseDayModal}.test.js`

**Interfaces:**
- Consumes: `ledgerApi`, `parseAmount`, `LedgerModal`, `useLedgerSetup`
- Produces: `EntryModal({ type, entry, date, branchId, onSaved, onClose })`, `EntryRow({ entry, onOpen })`, `EntryHistory({ entryId })`

- [ ] **Step 1: Kırılan testleri yaz**

```js
test('kart seçilince banka sorulur, bankasız kaydedilmez');
test('1250.50 yazınca 1250.5 gönderilir');
test('hatadan sonra yeniden gönderimde aynı requestId kullanılır'); // pencere yeniden açılınca yeni requestId
test('kaydederken düğme kilitlenir');
test('editable=false kayıtta alanlar kapalıdır ve lockReason görünür');
test('eski kaydın pasif bankası seçeneklerde "(pasif)" ile durur');
test('sayım farkı: 7.000 / 7.960 → "Kasada ₺960,00 eksik."');
```

- [ ] **Step 2: Kırıldığını gör.** `CI=true npm test -- --watchAll=false components/gunluk`
- [ ] **Step 3: Yaz.** Düzen taslaktaki "Bugün" ekranıdır. Kasa satırında: olması gereken nakit, "Say ve kapat", "Para koy", "Para al", "Aktar", "Bankaya yatır"; kapalıysa fark ve son kapanışta "Günü aç" (sebep ister). Komisyon, gider sütununda "Banka kesintisi" satırı olarak görünür ki sütun toplamı tutsun. Son kullanılan kasa `localStorage` içinde kullanıcı adına göre saklanır. İptal sebep ister. Kayıttan sonra yalnızca gün verisi tazelenir. İpucu metinleri:
  - Nakit satış "Seçtiğiniz kasadaki nakde eklenir."; kart "Banka ödeyene kadar “Bankada bekliyor” görünür."; havale "Seçtiğiniz bankadaki hesaba geçmiş sayılır."
  - Nakit gider "Seçtiğiniz kasadaki nakitten düşer."; diğer gider "Kasadaki nakit değişmez."
- [ ] **Step 4: Geçtiğini gör**, lint temiz.
- [ ] **Step 5: Commit** `Günlük: Bugün ekranı`

---

### Task 11: Banka takibi ekranı

**Files:**
- Create: `pages/gunluk/BankPage.js`, `components/gunluk/{SettlementModal,SettlementDetail}.js`
- Test: `components/gunluk/__tests__/SettlementModal.test.js`

**Interfaces:**
- Consumes: `ledgerApi.pending/settle/settlement/cancelSettlement`, `settlementPreview`, `ledgerApi.entries({ type: 'BANK_SETTLEMENT', bankId, from, to })`

- [ ] **Step 1: Kırılan testleri yaz**

```js
test('brüt 38.650,50, yatan 38.000 → kesinti ₺650,50 (%1,68)');
test('yatan brütten fazlaysa kaydedilmez, eksik satış uyarısı görünür');
test('düşülen iade kesintiden ayrılır ve "Müşteri iadesi" hatırlatması görünür');
```

- [ ] **Step 2: Kırıldığını gör**, **Step 3: yaz.** Banka kartları (bekleyen toplam ve adet), seçilebilir bekleyen satışlar ("Hepsini seç", güne göre sıralı), yatan ödemeler tablosu (satış, kesinti ve oranı, iade, hesaba geçen; varsayılan son 30 gün). Ödeme satırı içindeki satışları açar; "Ödemeyi geri al" sebep ister ve ne olacağını yazar: "N satış yeniden bankada bekliyor olacak." Yetkisi olmayan seçim kutularını görmez.
- [ ] **Step 4: Geçtiğini gör**, lint temiz.
- [ ] **Step 5: Commit** `Günlük: banka takibi ekranı`

---

### Task 12: Giderler ve Tüm hareketler ekranları

**Files:**
- Create: `pages/gunluk/{ExpensesPage,EntriesPage}.js`, `components/gunluk/LedgerFilters.js`
- Test: `components/gunluk/__tests__/LedgerFilters.test.js`

**Interfaces:**
- Consumes: `ledgerApi.entries/expenseSummary`, `EntryRow`, `EntryModal`, mevcut `PaginationControls`
- Produces: `LedgerFilters({ value, onChange })`; filtreler adres çubuğundaki sorgu parametrelerinde durur

- [ ] **Step 1: Kırılan testi yaz:** filtre değişince `page` 0'a döner; "Temizle" bütün filtreleri kaldırır.
- [ ] **Step 2: Kırıldığını gör**, **Step 3: yaz.** Giderler: varsayılan içinde bulunulan ay, türlere göre yatay çubuklar, ödeme listesi, "Gider ekle". Tüm hareketler: belgedeki bütün filtreler, filtrenin tamamına ait toplam satırı, "İptal edilenleri göster" (üstü çizili ve "İptal" etiketi). Arama 300 ms bekler; geç gelen eski yanıt yenisinin üstüne yazmaz. Dar ekranda tablo satır kartına döner.
- [ ] **Step 4: Geçtiğini gör.** `CI=true npm test -- --watchAll=false && npm run lint && CI=false npm run build`
- [ ] **Step 5: Commit** `Günlük: giderler ve tüm hareketler ekranları`

---

### Task 13: Uçtan uca doğrulama ve kullanım notu

**Files:**
- Create: `docs/GUNLUK_KULLANIM_KILAVUZU.md`
- Modify: bulunan hatalara göre

- [ ] **Step 1:** Görev 1'deki PostgreSQL ile backend, `npm start` ile frontend açılır; panel `admin.localhost:3000` adresindedir.
- [ ] **Step 2: Yönetici olarak dene:** iki mağaza ve üç kasa aç, yetki ver, 10.000 ₺ kart satışı gir, 9.800 ₺ yatış işle (gider 200, bekleyen 0), geri al (bekleyen 10.000), kasayı 50 ₺ eksik kapat, ertesi günün bakiyesine bak.
- [ ] **Step 3: Günlük Kullanıcısı olarak dene:** giriş `/gunluk` açar; diğer mağaza hiçbir yerde görünmez; konsolda ve ağda tekrarlayan 403 yoktur. Yetkisi kaldırılınca yenilemede erişimi biter.
- [ ] **Step 4: Stok rolü ve yönetici için gerileme:** Depo ve E-Ticaret geçişi, bildirimler ve stok ekranı eskisi gibi çalışır.
- [ ] **Step 5: 390 ve 1280 px genişlikte** beş ekranın ve pencerelerin görüntüsünü al; yatay taşma 0 olmalı.
- [ ] **Step 6: Kısa kılavuzu yaz:** ilk kurulum sırası (mağaza → kasa → banka → devreden alacak → yetki), günlük akış, banka ödemesi, gün sonu.
- [ ] **Step 7:** `mvn -B clean test` ve frontend test, lint, build son kez temiz; `docker stop gunluk-pg`.
- [ ] **Step 8: Commit** `Günlük: kullanım kılavuzu`

## Yayına alma notu

Canlıya çıkarken V119 kendiliğinden çalışır, mevcut tabloları değiştirmez. Railway'de backend ve frontend ayrı servistir, ikisi de yeniden yayınlanmalıdır. Geri dönüş gerekirse eski sürüm yeni tablolarla sorunsuz çalışır; yalnızca `FINANCE` rolü verilmiş kullanıcılar eski sürümde rol okuma hatası verir, önce rolleri değiştirilmelidir.
