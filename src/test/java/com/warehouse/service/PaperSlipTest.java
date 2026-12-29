package com.warehouse.service;

import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.DeliveryReceiptDto;
import com.warehouse.dto.DeliveryReceiptFilter;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.ProductType;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.enums.WarehouseType;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Elle yazılan depo fişi sisteme sonradan giriliyor, bazen iki kişi tarafından. Aynı fiş ikinci kez
 * girilirse aynı mal stoktan iki kez düşer.
 *
 * <p>Mükerrer engelinin kısmi indeksi yalnızca V122'dedir. Eşzamanlı kayıt testleri H2'de aynı adlı
 * düz bir indeks açar; asıl indeks bu sınıf PostgreSQL ile çalıştırılınca denenir.</p>
 */
class PaperSlipTest extends OrderReservationFixture {

    private static final String SLIP_INDEX = "uq_stock_transfers_paper_slip";
    /** İkinci kaydın indekse dayanması için tanınan süre; H2'nin kilit bekleme sınırının altında. */
    private static final long HEAD_START_MS = 700;
    private static final LocalDateTime SLIP_DATE = LocalDateTime.now().minusDays(9).withNano(0);
    private static final String SLIP_DAY = SLIP_DATE.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));

    @Autowired private MockMvc mockMvc;
    @Autowired private DeliveryReceiptService receiptService;
    @Autowired private PlatformTransactionManager transactionManager;

    private Stock washer;
    private Stock fridge;

    @BeforeEach
    void stockTheWarehouse() {
        washer = stock(product("Çamaşır Makinesi"), warehouseA, 10, 0);
        fridge = stock(product("Buzdolabı"), warehouseA, 10, 0);
    }

    // ─── Mükerrer engeli ─────────────────────────────────────────────────────

    @Test
    @DisplayName("Aynı depoda aynı fiş ikinci kez girilemez; hata ilk makbuzu gösterir, stok düşmez")
    void sameSlipInTheSameWarehouseIsRejectedWithTheFirstReceipt() throws Exception {
        DeliveryReceiptDto first = enter("Ş-12", washer).receipt();

        mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON)
                        .content(slipJson("Ş-12", fridge)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TRANSFER_012"))
                .andExpect(jsonPath("$.message").value(alreadyEntered("Ş-12", first)));

        assertStock(fridge, 10);
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"ş 12", "Ş12", "  ş.12 / ", "ş–12"})
    @DisplayName("Boşluk, noktalama ve büyük/küçük harf farkı aynı fiştir")
    void spacingPunctuationAndCaseDoNotMatter(String sameSlip) {
        DeliveryReceiptDto first = enter("Ş-12", washer).receipt();

        isRefused(() -> enter(sameSlip, fridge), ErrorCode.PAPER_SLIP_ALREADY_ENTERED,
                alreadyEntered(sameSlip.trim(), first));
    }

    @ParameterizedTest(name = "\"{0}\" ve \"{1}\"")
    @CsvSource({"Ş-12, 12", "012, 12", "İ-7, 7", "A-12, B-12"})
    @DisplayName("Türkçe harf ve baştaki sıfır atılmaz: bunlar ayrı fiştir")
    void turkishLettersAreNotDropped(String first, String second) {
        enter(first, washer);

        enter(second, fridge);

        assertStock(washer, 9);
        assertStock(fridge, 9);
    }

    @ParameterizedTest(name = "\"{0}\" → {1}")
    @CsvSource({"Ş-12, s12", "ş 12, s12", "I-5, i5", "ı-5, i5", "İ-5, i5", "i-5, i5", "0012, 0012", "'Ğ/Ü ö.ç', guoc"})
    void theKeyKeepsOnlyLettersAndDigits(String slipNo, String key) {
        assertThat(PaperSlipService.keyOf(slipNo)).isEqualTo(key);
    }

    @Test
    void sameNumberInAnotherWarehouseIsAccepted() {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        enter("Ş-12", washer);

        enter("Ş-12", elsewhere);

        assertStock(elsewhere, 4);
    }

    @Test
    void cancelledOrDeletedReceiptFreesTheNumber() {
        Long deleted = enter("Ş-12", washer).transfer().getId();
        transferService.deleteTransfer(deleted, null);
        Long cancelled = enter("Ş-12", washer).transfer().getId();
        jdbc.update("UPDATE stock_transfers SET status = 'CANCELLED' WHERE id = ?", cancelled);

        assertThat(enter("Ş-12", fridge).receipt().getPaperSlipNo()).isEqualTo("Ş-12");
    }

    // ─── Aynı anda iki kayıt ─────────────────────────────────────────────────

    @Test
    @DisplayName("Aynı fiş aynı anda iki kez kaydedilirse ikincisi ilk makbuzu gösteren hatayı alır")
    void simultaneousEntriesOfOneSlipLeaveOneReceipt() throws Exception {
        withSlipIndex(() -> {
            Race race = race(() -> enter("Ş-12", washer), () -> enter("ş 12", fridge));

            assertThat(race.failure()).isInstanceOfSatisfying(WarehouseManagementException.class, e -> {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAPER_SLIP_ALREADY_ENTERED);
                assertThat(e).hasMessage(alreadyEntered("ş 12", race.first().receipt()));
            });
            assertStock(washer, 9);
            assertStock(fridge, 10);
        });
    }

    @Test
    @DisplayName("Deposu değiştirilen fiş, o anda öbür depoda girilen aynı numarayla çakışırsa taşınmaz")
    void movingASlipWhileTheSameNumberIsEnteredThereIsRefused() throws Exception {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        Stock target = stock(fridge.getProduct(), warehouseB, 5, 0);
        Long moving = enter("Ş-12", washer).transfer().getId();

        withSlipIndex(() -> {
            Race race = race(() -> enter("Ş-12", target), () -> edit(moving, null, elsewhere, 1));

            assertThat(race.failure()).isInstanceOfSatisfying(WarehouseManagementException.class, e -> {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAPER_SLIP_ALREADY_ENTERED);
                assertThat(e).hasMessage(alreadyEntered("Ş-12", race.first().receipt()));
            });
            assertStock(washer, 9);
            assertStock(elsewhere, 5);
        });
    }

    @Test
    @DisplayName("Başka bir veritabanı kuralının ihlali mükerrer fiş sayılmaz")
    void anotherViolationIsNotReportedAsADuplicateSlip() {
        assertThat(PaperSlipService.isDuplicateSlip(new DataIntegrityViolationException("kayıt",
                new IllegalStateException("violates unique constraint \"products_sku_key\"")))).isFalse();
        assertThat(PaperSlipService.isDuplicateSlip(new DataIntegrityViolationException("kayıt",
                new IllegalStateException("\"" + SLIP_INDEX + "\" tekil kısıtlamasını ihlal eder")))).isTrue();
    }

    // ─── Tarih ve biçim ──────────────────────────────────────────────────────

    @Test
    @DisplayName("Fişin çıkış tarihi zorunludur, gelecek olamaz ve ileri tarihli teslimat yapılamaz")
    void slipNeedsItsDateAndCannotBePlanned() {
        ServiceHandoverRequest undated = slip("Ş-12", washer);
        undated.setHandedOverAt(null);
        isRefused(() -> save(undated), ErrorCode.VALIDATION_ERROR, "Elle fişin çıkış tarihini girin");

        ServiceHandoverRequest future = slip("Ş-12", washer);
        future.setHandedOverAt(LocalDateTime.now().plusDays(1));
        isRefused(() -> save(future), ErrorCode.VALIDATION_ERROR, "Elle fişin çıkış tarihi gelecekte olamaz");

        ServiceHandoverRequest planned = slip("Ş-12", washer);
        planned.setScheduledDeliveryAt(LocalDateTime.now().plusDays(3));
        isRefused(() -> save(planned), ErrorCode.VALIDATION_ERROR,
                "Elle fişi olan çıkış ileri tarihli olamaz; mal zaten çıkmıştır");

        assertStock(washer, 10);
        assertThat(save(slip("Ş-12", washer)).transfer().getTransferDate()).isEqualTo(SLIP_DATE);
    }

    @Test
    @DisplayName("Şablonun yanlış saydığı bir kelimeyle yazılan fiş no da basılır")
    void aSlipNumberThatReadsAsFalseIsStillPrinted() throws Exception {
        assertThat(pdfText(enter("NO", washer).transfer().getId())).containsPattern("Elle Fiş No\\s+NO");
    }

    @ParameterizedTest(name = "\"{0}\"")
    @ValueSource(strings = {"", "   ", "-/."})
    void aSlipNumberWithoutLetterOrDigitIsRefused(String empty) {
        isRefused(() -> enter(empty, washer), ErrorCode.VALIDATION_ERROR,
                "Fiş numarası en az bir harf ya da rakam içermelidir");
        assertStock(washer, 10);
    }

    @Test
    void theLongestAllowedSlipNumberIsSavedAndALongerOneIsABadRequest() throws Exception {
        String longest = "Ş".repeat(50);

        assertThat(enter(longest, washer).transfer().getPaperSlipNo()).isEqualTo(longest);
        mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON)
                        .content(slipJson("Ş".repeat(51), fridge)))
                .andExpect(status().isBadRequest());
        assertStock(fridge, 10);
    }

    // ─── Makbuz ve arşiv ─────────────────────────────────────────────────────

    @Test
    @DisplayName("Fiş no basılır, sevkiyat ve makbuzda görünür, arşivde her yazılışıyla bulunur")
    void slipNumberIsPrintedAndSearchable() throws Exception {
        var saved = enter("Ş-12", washer);
        Long plain = save(request(fridge, 1)).transfer().getId();

        assertThat(saved.transfer().getPaperSlipNo()).isEqualTo("Ş-12");
        assertThat(saved.receipt().getPaperSlipNo()).isEqualTo("Ş-12");
        assertThat(pdfText(saved.transfer().getId())).containsPattern("Elle Fiş No\\s+Ş-12");
        assertThat(receiptService.renderHtml(plain, false)).doesNotContain("Elle Fiş No");
        for (String typed : List.of("Ş-12", "ş12", "S 12")) {
            assertThat(receiptService.search(DeliveryReceiptFilter.builder().search(typed).build(),
                    PageRequest.of(0, 50)).getContent())
                    .as("arama: %s", typed)
                    .extracting(DeliveryReceiptDto::getTransferId)
                    .contains(saved.transfer().getId());
        }
    }

    @Test
    @DisplayName("Fiş no kâğıda metin olarak basılır, eksik bilgisi basılmaz")
    void theSlipNumberIsEscapedAndTheShortageIsNotPrinted() throws Exception {
        ServiceHandoverRequest request = slip("<b>7</b>", washer);
        request.getItems().get(0).setQuantity(13);
        request.setAcknowledgedShortages(List.of(new AcknowledgedShortage(washer.getProduct().getId(), 3)));

        Long id = save(request).transfer().getId();

        assertThat(receiptService.renderHtml(id, false)).contains("&lt;b&gt;7&lt;/b&gt;").doesNotContain("<b>7</b>");
        assertThat(pdfText(id)).contains("<b>7</b>").doesNotContainPattern("(?iu)eksik(?!siz)");
    }

    @Test
    @DisplayName("Fiş satırı, iadesi de olan dolu bir makbuzu ikinci sayfaya taşırmaz")
    void theSlipRowKeepsTheReceiptOnOnePage() throws Exception {
        Order order = order(ayse, OrderStatus.PAID, share(washer, 1));
        ServiceHandoverRequest request = slip("Ş-12", washer);
        request.setOrderId(order.getId());
        request.setHandoverToName("Yıldız Kargo ve Nakliyat Limited Şirketi");
        request.setHandoverToPhone("0553 261 33 03");
        request.setHandedOverBy("Mehmet Güneş");
        request.setNotes("Ürünler asansörle çıkarıldı, ambalajlar müşteride bırakıldı.");

        Long id = save(request).transfer().getId();
        jdbc.update("UPDATE stock_transfers SET returned_quantity = 1 WHERE id = ?", id);

        try (PDDocument document = PDDocument.load(receiptService.renderPdf(id, "admin"))) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
        }
    }

    // ─── Düzeltme ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Yalnızca fiş no'nun düzeltilmesi geçmişe yazılır; stok ve kalemdeki eksik değişmez")
    void correctingOnlyTheSlipNumberIsRecorded() {
        ServiceHandoverRequest request = slip("Ş-12", washer);
        request.getItems().get(0).setQuantity(13);
        request.setAcknowledgedShortages(List.of(new AcknowledgedShortage(washer.getProduct().getId(), 3)));
        Long id = save(request).transfer().getId();
        // Eksik mal sonradan geldi; fiş no düzeltmesi, eksiğe yol açan makbuzun izini silmemeli.
        jdbc.update("UPDATE stocks SET quantity = 7 WHERE id = ?", washer.getId());

        var edited = edit(id, " Ş-13 ", washer, 13);

        assertThat(edited.transfer().getPaperSlipNo()).isEqualTo("Ş-13");
        assertThat(edited.receipt().getPaperSlipNo()).isEqualTo("Ş-13");
        assertThat(edited.receipt().getEditCount()).isEqualTo(1);
        assertThat(receiptService.revisions(id)).singleElement().satisfies(revision -> {
            assertThat(revision.getPaperSlipBefore()).isEqualTo("Ş-12");
            assertThat(revision.getPaperSlipAfter()).isEqualTo("Ş-13");
            assertThat(revision.getReason()).isEqualTo("yanlış yazılmış");
            assertThat(revision.getItemsAfter()).isEqualTo(revision.getItemsBefore());
        });
        assertThat(auditDetails(id)).anySatisfy(details -> assertThat(details).contains("Fiş no: Ş-12 → Ş-13"));
        assertStock(washer, 7);
        assertThat(transferService.getTransferByIdOrThrow(id).getItems())
                .extracting(StockTransferItem::getShortageQuantity).containsExactly(3);
        // Eski numara boşa çıktı, yenisi doldu.
        enter("Ş-12", fridge);
        isRefused(() -> enter("ş13", fridge), ErrorCode.PAPER_SLIP_ALREADY_ENTERED,
                alreadyEntered("ş13", edited.receipt()));
    }

    @Test
    @DisplayName("Fiş no ile birlikte adet de düzeltilebilir")
    void theSlipNumberAndTheQuantityChangeTogether() {
        Long id = enter("Ş-12", washer).transfer().getId();

        edit(id, "Ş-13", washer, 4);

        assertStock(washer, 6);
        assertThat(receiptService.revisions(id)).singleElement().satisfies(revision -> {
            assertThat(revision.getPaperSlipAfter()).isEqualTo("Ş-13");
            assertThat(revision.getItemsAfter()).singleElement()
                    .satisfies(line -> assertThat(line.getQuantity()).isEqualTo(4));
        });
        assertThat(auditDetails(id)).anySatisfy(details -> assertThat(details).contains("Fiş no: Ş-12 → Ş-13"));
    }

    @Test
    @DisplayName("Fiş no gönderilmeyen düzeltme numarayı silmez; hiçbir şey değişmediyse kayıt durur")
    void anEditWithoutASlipNumberKeepsIt() {
        Long id = enter("Ş-12", washer).transfer().getId();

        assertThat(edit(id, null, washer, 2).receipt().getPaperSlipNo()).isEqualTo("Ş-12");
        isRefused(() -> edit(id, "Ş-12", washer, 2), ErrorCode.VALIDATION_ERROR, "Kaydedilecek bir değişiklik yok.");
        isRefused(() -> edit(id, " ", washer, 2), ErrorCode.VALIDATION_ERROR,
                "Fiş numarası en az bir harf ya da rakam içermelidir");
    }

    @Test
    @DisplayName("Fiş no yalnızca yazılışı düzeltilirken kendisiyle çakışmaz, başka fişle çakışır")
    void aCorrectionIsCheckedAgainstOtherReceiptsOnly() {
        DeliveryReceiptDto first = enter("Ş-12", washer).receipt();
        Long id = enter("Ş-13", fridge).transfer().getId();

        assertThat(edit(id, "ş 13", fridge, 1).receipt().getPaperSlipNo()).isEqualTo("ş 13");
        isRefused(() -> edit(id, "ş 12", fridge, 1), ErrorCode.PAPER_SLIP_ALREADY_ENTERED,
                alreadyEntered("ş 12", first));
        assertThat(receiptService.findByTransfer(id).getPaperSlipNo()).isEqualTo("ş 13");
    }

    @Test
    @DisplayName("Makbuz, aynı fişin girildiği depoya taşınamaz")
    void movingToAWarehouseThatHasTheSlipIsRefused() {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        DeliveryReceiptDto first = enter("Ş-12", elsewhere).receipt();
        Long id = enter("Ş-12", washer).transfer().getId();

        isRefused(() -> edit(id, null, elsewhere, 1), ErrorCode.PAPER_SLIP_ALREADY_ENTERED,
                alreadyEntered("Ş-12", first));

        assertStock(washer, 9);
        assertStock(elsewhere, 4);
    }

    @Test
    void aPlannedDeliveryCannotGetASlipNumber() {
        Long planned = plan(null, warehouseA, washer.getProduct(), 1).transfer().getId();

        isRefused(() -> edit(planned, "Ş-12", washer, 1), ErrorCode.VALIDATION_ERROR,
                "Elle fişi olan çıkış ileri tarihli olamaz; mal zaten çıkmıştır");
    }

    // ─── Kalemleri kilitli makbuzda yalnızca fiş no ──────────────────────────

    @Test
    @DisplayName("İadesi olan makbuzun yanlış fiş no'su düzeltilir ve numara asıl fişe kalır")
    void aReturnDoesNotBlockTheSlipNumber() {
        Long mistyped = enter("110", washer, 2).transfer().getId();
        giveBackOne(mistyped);

        var edited = edit(mistyped, "101", washer, 2);

        assertThat(edited.receipt().getPaperSlipNo()).isEqualTo("101");
        assertThat(edited.transfer().getReturnedQuantity()).isEqualTo(1);
        assertThat(receiptService.revisions(mistyped)).singleElement().satisfies(revision -> {
            assertThat(revision.getPaperSlipBefore()).isEqualTo("110");
            assertThat(revision.getPaperSlipAfter()).isEqualTo("101");
        });
        assertStock(washer, 9);
        assertThat(enter("110", fridge).receipt().getPaperSlipNo()).isEqualTo("110");
    }

    @Test
    @DisplayName("İadesi olan makbuzda fiş no ile birlikte adet, ürün ya da depo değiştirilemez")
    void aReturnStillLocksTheLinesAndTheWarehouse() {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        Long id = enter("110", washer, 2).transfer().getId();
        giveBackOne(id);
        String locked = "Bu çıkış için iade kaydı var; kalemleri artık değiştirilemez. "
                + "Eksik/fazla ürünü iade ya da yeni bir çıkışla düzeltin.";

        isRefused(() -> edit(id, "101", washer, 1), ErrorCode.VALIDATION_ERROR, locked);
        isRefused(() -> edit(id, "101", fridge, 2), ErrorCode.VALIDATION_ERROR, locked);
        isRefused(() -> edit(id, "101", elsewhere, 2), ErrorCode.VALIDATION_ERROR, locked);

        assertStock(washer, 9);
        // Satır numarası boşalmış kalem, başka depodaki satırla da aynı sayılmaz.
        deleteRow(washer);
        isRefused(() -> edit(id, "101", elsewhere, 2), ErrorCode.VALIDATION_ERROR, locked);

        assertThat(receiptService.findByTransfer(id).getPaperSlipNo()).isEqualTo("110");
        assertStock(elsewhere, 5);
    }

    @Test
    @DisplayName("Emanet satırı silinmiş makbuzun fiş no'su düzeltilir, başka sahibin satırına geçilemez")
    void aDeletedConsignmentRowDoesNotBlockTheSlipNumber() {
        makeConsignment(warehouseA);
        Long id = enter("110", washer, 10).transfer().getId();
        deleteRow(washer);
        Stock anotherOwner = stock(washer.getProduct(), warehouseA, 10, 0);

        isRefused(() -> edit(id, "101", anotherOwner, 10), ErrorCode.PRODUCT_NOT_IN_WAREHOUSE,
                ErrorCode.PRODUCT_NOT_IN_WAREHOUSE.getMessage());
        var edited = editWithoutRow(id, "101", washer, 10);

        assertThat(edited.receipt().getPaperSlipNo()).isEqualTo("101");
        assertStock(anotherOwner, 10);
    }

    @Test
    @DisplayName("Yalnızca fiş no düzeltilirken yöneticinin sildiği stok satırı geri açılmaz")
    void aSlipCorrectionDoesNotReopenADeletedRow() {
        Long id = enter("110", washer, 10).transfer().getId();
        deleteRow(washer);

        editWithoutRow(id, "101", washer, 10);

        assertThat(receiptService.findByTransfer(id).getPaperSlipNo()).isEqualTo("101");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stocks WHERE product_id = ?", Integer.class,
                washer.getProduct().getId())).as("ürünün stok satırı").isZero();
    }

    @Test
    @DisplayName("Silinen satırın yerine açılan satırı gönderen form, normal depoda aynı kalemi göndermiş sayılır")
    void theReplacementOfADeletedRowIsTheSameLine() {
        Long id = enter("110", washer, 2).transfer().getId();
        giveBackOne(id);
        deleteRow(washer);
        Stock reopened = stock(washer.getProduct(), warehouseA, 4, 0);

        assertThat(edit(id, "101", reopened, 2).receipt().getPaperSlipNo()).isEqualTo("101");

        assertStock(reopened, 4);
    }

    @Test
    @DisplayName("Set yazılmış eski makbuzun fiş no'su düzeltilir, seti yine değiştirilemez")
    void aSetOnAnOldReceiptDoesNotBlockTheSlipNumber() {
        Long id = enter("110", washer, 2).transfer().getId();
        jdbc.update("UPDATE products SET product_type = ? WHERE id = ?", ProductType.BUNDLE.name(),
                washer.getProduct().getId());

        assertThatThrownBy(() -> edit(id, "101", washer, 3)).hasMessageContaining("setin içindeki ürünleri");
        assertThat(edit(id, "101", washer, 2).receipt().getPaperSlipNo()).isEqualTo("101");

        assertStock(washer, 8);
    }

    @Test
    @DisplayName("Başkasının o arada değiştirdiği makbuzda yalnızca fiş no da eski formdan yazılamaz")
    void aStaleFormCannotOverwriteTheSlipNumber() {
        var saved = enter("110", washer, 2);
        HandoverContentsUpdateRequest stale = edition("101", washer, 2);
        stale.setExpectedUpdatedAt(LocalDateTime.now().minusHours(1));

        assertThatThrownBy(() -> handoverService.editContents(saved.transfer().getId(), stale, "admin"))
                .hasMessageContaining("başka biri tarafından değiştirildi");

        assertThat(receiptService.findByTransfer(saved.transfer().getId()).getPaperSlipNo()).isEqualTo("110");
    }

    @Test
    void onlyAnAdminCorrectsTheSlipNumber() throws Exception {
        Long id = enter("Ş-12", washer).transfer().getId();
        String body = """
                {"sourceWarehouseId": %d, "reason": "yanlış yazılmış", "paperSlipNo": "Ş-13",
                 "items": [{"productId": %d, "stockId": %d, "quantity": 1}]}
                """.formatted(warehouseA.getId(), washer.getProduct().getId(), washer.getId());

        mockMvc.perform(put("/api/admin/stock-transfers/" + id + "/handover-contents")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/admin/stock-transfers/" + id + "/handover-contents")
                        .with(user("admin").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receipt.paperSlipNo").value("Ş-13"));
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    private ServiceHandoverService.Result enter(String slipNo, Stock row) {
        return enter(slipNo, row, 1);
    }

    private ServiceHandoverService.Result enter(String slipNo, Stock row, int quantity) {
        ServiceHandoverRequest request = slip(slipNo, row);
        request.getItems().get(0).setQuantity(quantity);
        return save(request);
    }

    private ServiceHandoverService.Result save(ServiceHandoverRequest request) {
        return handoverService.handOver(request, "admin");
    }

    private ServiceHandoverService.Result edit(Long transferId, String slipNo, Stock row, int quantity) {
        return handoverService.editContents(transferId, edition(slipNo, row, quantity), "admin");
    }

    /** Stok satırı silinmiş kalem, sevkiyatta satır numarasız durur ve öyle geri gönderilir. */
    private ServiceHandoverService.Result editWithoutRow(Long transferId, String slipNo, Stock row, int quantity) {
        HandoverContentsUpdateRequest request = edition(slipNo, row, quantity);
        request.getItems().get(0).setStockId(null);
        return handoverService.editContents(transferId, request, "admin");
    }

    private static HandoverContentsUpdateRequest edition(String slipNo, Stock row, int quantity) {
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(row.getWarehouse().getId());
        request.setItems(List.of(line(row, quantity)));
        request.setPaperSlipNo(slipNo);
        request.setReason("yanlış yazılmış");
        return request;
    }

    private void giveBackOne(Long transferId) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT id FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, transferId));
        line.setQuantity(1);
        TransferReturnRequest request = new TransferReturnRequest();
        // Aynı saat vuruşunda girilen iade, yuvarlanan çıkış saatinden önce görünebilir.
        request.setReturnedAt(LocalDateTime.now().plusSeconds(1));
        request.setReason(TransferReturnReason.SURPLUS);
        request.setItems(List.of(line));
        transferService.recordReturn(transferId, request);
    }

    private void makeConsignment(Warehouse warehouse) {
        jdbc.update("UPDATE warehouses SET warehouse_type = ? WHERE id = ?",
                WarehouseType.EMANET_DEPO.name(), warehouse.getId());
    }

    /** Yabancı anahtar üretimde kalemin satır numarasını boşaltır. */
    private void deleteRow(Stock row) {
        jdbc.update("UPDATE stock_transfer_items SET stock_id = NULL WHERE stock_id = ?", row.getId());
        jdbc.update("DELETE FROM stocks WHERE id = ?", row.getId());
    }

    private static ServiceHandoverRequest slip(String slipNo, Stock row) {
        ServiceHandoverRequest request = request(row, 1);
        request.setPaperSlipNo(slipNo);
        request.setHandedOverAt(SLIP_DATE);
        return request;
    }

    private static ServiceHandoverRequest request(Stock row, int quantity) {
        Warehouse from = row.getWarehouse();
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(from.getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setItems(List.of(line(row, quantity)));
        return request;
    }

    private static ServiceHandoverRequest.Item line(Stock row, int quantity) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setProductId(row.getProduct().getId());
        line.setStockId(row.getId());
        line.setQuantity(quantity);
        return line;
    }

    private String slipJson(String slipNo, Stock row) {
        return """
                {"sourceWarehouseId": %d, "customerFullName": "Fatma Demir", "customerPhone": "05001234567",
                 "customerAddress": "Niğde", "paperSlipNo": "%s", "handedOverAt": "%s",
                 "items": [{"productId": %d, "quantity": 1}]}
                """.formatted(warehouseA.getId(), slipNo,
                SLIP_DATE.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")), row.getProduct().getId());
    }

    // ─── Eşzamanlılık ────────────────────────────────────────────────────────

    private interface Job {
        ServiceHandoverService.Result run();
    }

    private record Race(ServiceHandoverService.Result first, Throwable failure) {}

    /** İkinci iş, birincinin henüz tamamlanmamış işlemi sürerken başlar. */
    private Race race(Job first, Job second) throws Exception {
        SecurityContext admin = SecurityContextHolder.getContext();
        ExecutorService colleague = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<Future<Throwable>> waiting = new AtomicReference<>();
            ServiceHandoverService.Result result = new TransactionTemplate(transactionManager).execute(status -> {
                ServiceHandoverService.Result done = first.run();
                waiting.set(colleague.submit(() -> {
                    SecurityContextHolder.setContext(admin);
                    try {
                        second.run();
                        return null;
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
                assertThatThrownBy(() -> waiting.get().get(HEAD_START_MS, TimeUnit.MILLISECONDS))
                        .as("ikinci kayıt birincinin bitmesini beklemeli").isInstanceOf(TimeoutException.class);
                return done;
            });
            return new Race(result, waiting.get().get(30, TimeUnit.SECONDS));
        } finally {
            colleague.shutdownNow();
        }
    }

    private interface Scenario {
        void run() throws Exception;
    }

    private void withSlipIndex(Scenario scenario) throws Exception {
        String database = jdbc.execute((ConnectionCallback<String>)
                connection -> connection.getMetaData().getDatabaseProductName());
        if ("PostgreSQL".equals(database)) {
            scenario.run();
            return;
        }
        jdbc.execute("CREATE UNIQUE INDEX " + SLIP_INDEX + " ON stock_transfers (source_warehouse_id, paper_slip_key)");
        try {
            scenario.run();
        } finally {
            jdbc.execute("DROP INDEX " + SLIP_INDEX);
        }
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    private static String alreadyEntered(String slipNo, DeliveryReceiptDto first) {
        return "\"%s\" numaralı fiş bu depo için zaten girilmiş: %s, %s, Fatma Demir."
                .formatted(slipNo, first.getReceiptNo(), SLIP_DAY);
    }

    private static void isRefused(ThrowingCallable action, ErrorCode expected, String message) {
        assertThatThrownBy(action).isInstanceOfSatisfying(WarehouseManagementException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected)).hasMessage(message);
    }

    private void assertStock(Stock row, int quantity) {
        assertThat(stockRepository.findById(row.getId()).orElseThrow().getQuantity())
                .as("%s adedi", row.getProduct().getName()).isEqualTo(quantity);
    }

    private List<String> auditDetails(Long transferId) {
        return jdbc.queryForList("SELECT details FROM audit_logs WHERE entity_type = 'StockTransfer' AND entity_id = ?",
                String.class, transferId);
    }

    private String pdfText(Long transferId) throws Exception {
        try (PDDocument document = PDDocument.load(receiptService.renderPdf(transferId, "admin"))) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        }
    }
}
