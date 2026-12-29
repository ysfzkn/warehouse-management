package com.warehouse.service;

import com.warehouse.dto.CarrierAssignmentRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.entity.Category;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.DeliveryReceiptKind;
import com.warehouse.enums.TransferApprovalStatus;
import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferType;
import com.warehouse.exception.StockShortageException;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.CategoryRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.WarehouseRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Depot exit — goods handed to a service company before the carrier is known.
 *
 * <p>The property that matters most here is not on the paper: the goods must leave the
 * books exactly once. The whole design routes this through the ordinary transfer so that
 * naming the driver afterwards cannot become a second departure, and these tests are what
 * hold that line.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ServiceHandoverTest {

    @Autowired private ServiceHandoverService handoverService;
    @Autowired private StockTransferService transferService;
    @Autowired private DeliveryReceiptService receiptService;
    @Autowired private StockRepository stockRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CategoryRepository categoryRepository;

    private Warehouse warehouse;
    private Product product;
    private Stock stock;

    /** The service company name carries every Turkish letter WinAnsi cannot encode. */
    private static final String SERVICE_NAME = "Işık Çğüöş Nakliyat Ltd. Şti.";

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", "pw",
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));

        Category category = new Category();
        category.setName("Devir Kategori");
        category.setSlug("devir-kategori-" + System.nanoTime());
        category = categoryRepository.save(category);

        product = new Product();
        product.setName("Buzdolabı Çift Kapılı");
        product.setSku("DVR-001");
        product.setSlug("devir-buzdolabi-" + System.nanoTime());
        product.setCategory(category);
        product = productRepository.save(product);

        warehouse = new Warehouse();
        warehouse.setName("Merkez Depo");
        warehouse.setLocation("Niğde");
        warehouse = warehouseRepository.save(warehouse);

        stock = new Stock();
        stock.setProduct(product);
        stock.setWarehouse(warehouse);
        stock.setQuantity(40);
        stock = stockRepository.save(stock);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** Oturumu verilen rolle yeniden kurar; setUp admin ile açıyor. */
    private void loginAs(String username, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(username, "pw",
                        List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private ServiceHandoverRequest request(int quantity) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(warehouse.getId());
        request.setHandoverToName(SERVICE_NAME);
        request.setHandoverToPhone("0553 261 33 03");
        request.setHandedOverBy("Mehmet Güneş");
        request.setCustomerFullName("Ayşe Gültekin");
        request.setCustomerPhone("05559876543");
        request.setCustomerAddress("Kale Mah. Paşakapı Cad. No: 28 Niğde");

        ServiceHandoverRequest.Item item = new ServiceHandoverRequest.Item();
        item.setProductId(product.getId());
        item.setQuantity(quantity);
        request.setItems(List.of(item));
        return request;
    }

    @Test
    @DisplayName("Servise teslim stoktan hemen düşer ve sevkiyat taşıyıcı bekler durumda kalır")
    void handoverDeductsStockImmediately() {
        var result = handoverService.handOver(request(3), "admin");

        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getQuantity())
                .as("mal fiziken çıktı, stok hemen düşmeli")
                .isEqualTo(37);
        // Nothing is held back: a reservation would mean the goods are still ours, and they
        // are not — they left the building when the paper was signed.
        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getReservedQuantity())
                .isZero();

        assertThat(result.transfer().getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(result.transfer().getTransferType()).isEqualTo(TransferType.CUSTOMER_DELIVERY);
        assertThat(result.transfer().isCarrierPending()).isTrue();
        assertThat(result.transfer().getDriverName()).isNull();
        assertThat(result.transfer().getVehiclePlate()).isNull();
        assertThat(result.transfer().getHandoverToName()).isEqualTo(SERVICE_NAME);
    }

    @Test
    @DisplayName("Depo çıkış makbuzu tek nüsha, DC serisinden ve devralan servisi taşır")
    void handoverReceiptIsSingleCopy() throws Exception {
        var result = handoverService.handOver(request(2), "admin");

        assertThat(result.receipt().getKind()).isEqualTo(DeliveryReceiptKind.SERVICE_HANDOVER);
        assertThat(result.receipt().getReceiptNo()).startsWith("DC-");
        assertThat(result.receipt().getHandoverToName()).isEqualTo(SERVICE_NAME);
        assertThat(result.receipt().getHandedOverByName()).isEqualTo("Mehmet Güneş");

        byte[] pdf = receiptService.renderPdf(result.transfer().getId(), "admin");
        try (PDDocument document = PDDocument.load(new ByteArrayInputStream(pdf))) {
            assertThat(document.getNumberOfPages())
                    .as("tek nüsha: servis yerinde imzalar, kâğıt bizde kalır")
                    .isEqualTo(1);
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("DEPO ÇIKIŞ MAKBUZU");
            assertThat(text).contains("Nakliyat");          // Turkish letters survived
            assertThat(text).doesNotContain("MÜŞTERİ NÜSHASI");
            // Tek kâğıt basıldığı için ayırt edici rozete gerek yok; taşıyıcı alanları da
            // açıklama yazısı yerine boş kalıyor.
            assertThat(text).doesNotContain("TEK NÜSHA");
            assertThat(text).doesNotContain("Sonradan belirlenecek");
        }
    }

    @Test
    @DisplayName("Taşıyıcı sonradan girilir; stok ikinci kez düşmez")
    void assigningCarrierDoesNotTouchStock() {
        var result = handoverService.handOver(request(5), "admin");
        int afterHandover = stockRepository.findById(stock.getId()).orElseThrow().getQuantity();

        CarrierAssignmentRequest carrier = new CarrierAssignmentRequest();
        carrier.setDriverName("Ahmet Yılmaz");
        carrier.setDriverTcId("12345678901");
        carrier.setDriverPhone("05551234567");
        carrier.setVehiclePlate("51 ats 303");

        StockTransfer updated = transferService.assignCarrier(result.transfer().getId(), carrier);

        assertThat(updated.isCarrierPending()).isFalse();
        assertThat(updated.getDriverName()).isEqualTo("Ahmet Yılmaz");
        assertThat(updated.getVehiclePlate()).isEqualTo("51 ATS 303");
        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getQuantity())
                .as("taşıyıcının adının yazılması ikinci bir çıkış değil")
                .isEqualTo(afterHandover);

        // Filling the carrier in twice would be an attempt to send the same goods out again.
        assertThatThrownBy(() -> transferService.assignCarrier(result.transfer().getId(), carrier))
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining("zaten girilmiş");
    }

    @Test
    @DisplayName("Taşıyıcı girildikten sonra da makbuz depo çıkış makbuzu olarak basılır")
    void receiptKeepsItsIdentityAfterCarrierIsKnown() throws Exception {
        var result = handoverService.handOver(request(1), "admin");
        String receiptNo = result.receipt().getReceiptNo();

        CarrierAssignmentRequest carrier = new CarrierAssignmentRequest();
        carrier.setDriverName("Ahmet Yılmaz");
        carrier.setDriverTcId("12345678901");
        carrier.setDriverPhone("05551234567");
        carrier.setVehiclePlate("51 ATS 303");
        transferService.assignCarrier(result.transfer().getId(), carrier);

        // Reprinting re-snapshots the shipment, so the driver now appears — but the document
        // is still the paper that was signed at the counter, with the same number.
        var reissued = receiptService.issue(result.transfer().getId(), "admin");
        assertThat(reissued.getKind()).isEqualTo(DeliveryReceiptKind.SERVICE_HANDOVER);
        assertThat(reissued.getReceiptNo()).isEqualTo(receiptNo);
        assertThat(reissued.getRevision()).isEqualTo(2);
        assertThat(reissued.getDriverName()).isEqualTo("Ahmet Yılmaz");

        byte[] pdf = receiptService.renderPdf(result.transfer().getId(), "admin");
        try (PDDocument document = PDDocument.load(new ByteArrayInputStream(pdf))) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("DEPO ÇIKIŞ MAKBUZU");
            assertThat(text).doesNotContain("Sonradan belirlenecek");
        }
    }

    @Test
    @DisplayName("Taşıyıcı girilince makbuz kaydına da işlenir; yeniden basım gerekmez")
    void assigningCarrierUpdatesTheReceiptRecord() {
        // Kâğıdın kapanış paragrafı bunu taahhüt ediyor: "Taşıyıcı araç ve sürücü bilgisi
        // belirlendiğinde bu belgenin kaydına işlenir." Kod bunu yapmıyordu — sevkiyat
        // güncelleniyor, makbuz kaydı boş kalıyordu ve makbuz listesi şoför girilmiş
        // olmasına rağmen kalıcı olarak "basımda yoktu" gösteriyordu.
        var result = handoverService.handOver(request(1), "admin");
        assertThat(result.receipt().getDriverName())
                .as("depo çıkışı basıldığında taşıyıcı henüz belli değil")
                .isNull();
        int revisionBefore = result.receipt().getRevision();

        CarrierAssignmentRequest carrier = new CarrierAssignmentRequest();
        carrier.setDriverName("Ahmet Yılmaz");
        carrier.setDriverTcId("12345678901");
        carrier.setDriverPhone("05551234567");
        carrier.setVehiclePlate("51 ATS 303");
        transferService.assignCarrier(result.transfer().getId(), carrier);

        // Yeniden basmadan, doğrudan kayıttan okunuyor.
        var stored = receiptService.findByTransfer(result.transfer().getId());
        assertThat(stored.getDriverName()).isEqualTo("Ahmet Yılmaz");
        assertThat(stored.getDriverPhone()).isEqualTo("05551234567");
        assertThat(stored.getVehiclePlate()).isEqualTo("51 ATS 303");

        // Basım sayacı artmamalı: bu bir yeniden basım değil, kaydın tamamlanması.
        assertThat(stored.getRevision()).isEqualTo(revisionBefore);
        // İmza tarafları kâğıdın imzalandığı andaki kişileri göstermeye devam etmeli.
        assertThat(stored.getHandedOverByName()).isEqualTo("Mehmet Güneş");
    }

    @Test
    @DisplayName("Taşıyıcı girilince makbuz yeni plakayla da aranabilir")
    void carrierBecomesSearchable() {
        // Arama normalleştirilmiş sütun üzerinden yapılıyor ve o sütun şoför ile plakayı da
        // kapsıyor. Kayıt güncellenirken sütun tazelenmezse plaka aramada bulunamazdı.
        var result = handoverService.handOver(request(1), "admin");

        CarrierAssignmentRequest carrier = new CarrierAssignmentRequest();
        // Fikstürdeki servis adı da "Işık" ile başlıyor; şoförü ona benzemeyen bir adla
        // arıyoruz, yoksa test taşıyıcı hiç işlenmese bile geçerdi.
        carrier.setDriverName("Ahmet Yılmaz");
        carrier.setDriverTcId("12345678901");
        carrier.setDriverPhone("05551234567");
        carrier.setVehiclePlate("51 ATS 303");
        transferService.assignCarrier(result.transfer().getId(), carrier);

        for (String term : new String[]{"YILMAZ", "ats 303"}) {
            var page = receiptService.search(
                    com.warehouse.dto.DeliveryReceiptFilter.builder().search(term).build(),
                    org.springframework.data.domain.PageRequest.of(0, 20));
            assertThat(page.getContent())
                    .as("'%s' aramasi makbuzu bulmali", term)
                    .extracting(com.warehouse.dto.DeliveryReceiptDto::getReceiptNo)
                    .contains(result.receipt().getReceiptNo());
        }
    }

    @Test
    @DisplayName("Çok kalemli makbuz taşar; her sayfa antetli ve sütun başlıklı basılır")
    void overflowPagesKeepTheSameFormat() throws Exception {
        // Bir sayfaya sığmayan makbuz kaçınılmaz. Kaçınılmaz olmayan, taşan sayfanın
        // antetsiz ve sütun başlıksız bir kalem listesi olarak basılması: o kâğıt tek
        // başına eline geçen kişiye hangi belgenin devamı olduğunu söylemez.
        Category category = new Category();
        category.setName("Taşma Kategori");
        category.setSlug("tasma-" + System.nanoTime());
        category = categoryRepository.save(category);

        ServiceHandoverRequest request = request(1);
        List<ServiceHandoverRequest.Item> lines = new java.util.ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            Product line = new Product();
            line.setName("Ankastre Set " + i + " — Fırın, Ocak ve Davlumbaz Üçlüsü");
            line.setSku(String.format("TSM-%04d", i));
            line.setSlug("tsm-" + i + "-" + System.nanoTime());
            line.setCategory(category);
            line = productRepository.save(line);

            Stock available = new Stock();
            available.setProduct(line);
            available.setWarehouse(warehouse);
            available.setQuantity(50);
            stockRepository.save(available);

            ServiceHandoverRequest.Item item = new ServiceHandoverRequest.Item();
            item.setProductId(line.getId());
            item.setQuantity(1);
            lines.add(item);
        }
        request.setItems(lines);

        var result = handoverService.handOver(request, "admin");
        String receiptNo = result.receipt().getReceiptNo();

        byte[] pdf = receiptService.renderPdf(result.transfer().getId(), "admin");
        try (PDDocument document = PDDocument.load(new ByteArrayInputStream(pdf))) {
            int pages = document.getNumberOfPages();
            assertThat(pages).as("yirmi kalem tek sayfaya sığmaz").isGreaterThan(1);

            for (int page = 1; page <= pages; page++) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document);

                assertThat(text)
                        .as("%d. sayfa antetsiz basılmış", page)
                        .contains("DEPO ÇIKIŞ MAKBUZU")
                        .contains(receiptNo);
                // Kalem satırı taşıyan her sayfa sütun başlıklarını da taşımalı; son sayfa
                // yalnızca imza bloğu olabilir, orada tablo hiç yok.
                if (text.contains("TSM-")) {
                    assertThat(text)
                            .as("%d. sayfada kalemler sütun başlıksız", page)
                            .contains("STOK KODU");
                }
            }

            // İmza yalnızca bir kez: her sayfada tekrarlansaydı hangisinin ıslak imzalı
            // asıl nüsha olduğu belirsizleşirdi.
            String whole = new PDFTextStripper().getText(document);
            assertThat(whole.split("TESLİM ALAN", -1).length - 1).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("Stok yetmiyorsa çıkış yapılamaz")
    void handoverRespectsAvailableStock() {
        assertThatThrownBy(() -> handoverService.handOver(request(999), "admin"))
                .isInstanceOf(WarehouseManagementException.class);

        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getQuantity())
                .isEqualTo(40);
    }

    @Test
    @DisplayName("Teslim eden ve teslim alan boş bırakılabilir; makbuz imza çizgisiyle basılır")
    void handoverPartiesAreOptional() throws Exception {
        ServiceHandoverRequest request = request(2);
        request.setHandoverToName(null);
        request.setHandoverToPhone(null);
        request.setHandedOverBy(null);

        var result = handoverService.handOver(request, "admin");

        // Kâğıt tezgâhta imzalanıyor; isimleri yazacak vakit olmadığında form yine de
        // basılabilmeli ve imza blokları elle doldurulmalı.
        assertThat(result.receipt().getKind()).isEqualTo(DeliveryReceiptKind.SERVICE_HANDOVER);
        assertThat(result.receipt().getReceiptNo()).startsWith("DC-");
        assertThat(result.receipt().getHandoverToName()).isNull();
        assertThat(result.receipt().getHandedOverByName()).isNull();

        byte[] pdf = receiptService.renderPdf(result.transfer().getId(), "admin");
        try (PDDocument document = PDDocument.load(new ByteArrayInputStream(pdf))) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            String text = new PDFTextStripper().getText(document);
            assertThat(text).contains("DEPO ÇIKIŞ MAKBUZU");
            assertThat(text).contains("TESLİM EDEN");
            assertThat(text).contains("TESLİM ALAN");
            // Boş servis satırı hiç basılmıyor: "-" eksik veri izlenimi verirdi.
            assertThat(text).doesNotContain("Teslim Alan Servis");
        }
    }

    @Test
    @DisplayName("Stok çıkış rolündeki kullanıcı da depo çıkış makbuzu düzenleyebilir")
    void stockOutUserCanIssueADepotExit() {
        // Kâğıdı imzalatan kişi çoğunlukla yönetici değil, tezgâhın başındaki depo
        // görevlisi. Yetki oraya açılmasaydı her çıkış için yöneticinin hesabıyla
        // giriş yapılırdı — sistemdeki her kaydın altında yanlış isim kalırdı.
        loginAs("depocu", "STOCK_OUT");

        var result = handoverService.handOver(request(3), "depocu");

        assertThat(result.transfer().getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getQuantity())
                .as("mal fiziken çıktı, rol ne olursa olsun stok düşmeli")
                .isEqualTo(37);
        assertThat(result.transfer().getCreatedBy()).isEqualTo("depocu");
    }

    @Test
    @DisplayName("Yönetici olmayanın depo çıkışı onay kuyruğunda asılı kalmaz")
    void stockOutHandoverDoesNotSitInTheApprovalQueue() {
        // createTransfer, yönetici olmayan her transferi onay kuyruğuna koyuyor. Depo
        // çıkışı hemen tamamlandığı için o satır kuyrukta kalsaydı yönetici onayladığında
        // startTransfer tamamlanmış bir transferi başlatmaya çalışır, hata verir ve işlem
        // geri sarıldığı için satır kuyruktan hiç düşmezdi.
        loginAs("depocu", "STOCK_OUT");

        var result = handoverService.handOver(request(3), "depocu");

        assertThat(result.transfer().getApprovalStatus())
                .as("onaylanacak bir şey yok: mal çıktı, kâğıt imzalandı")
                .isEqualTo(TransferApprovalStatus.NONE);
        assertThat(result.transfer().getApprovalNote()).isNull();
        assertThat(transferService.getTransferApprovals(TransferApprovalStatus.PENDING))
                .extracting(StockTransfer::getId)
                .doesNotContain(result.transfer().getId());
    }

    @Test
    @DisplayName("Stok giriş rolü depo çıkış makbuzu düzenleyemez")
    void stockInUserCannotIssueADepotExit() {
        // Stok girişi malı içeri alan roldür. Depodan mal çıkaran, stoğu anında düşüren
        // ve karşılığında imzalı evrak üreten bu yol ona açık olmamalı.
        loginAs("giriscisi", "STOCK_IN");

        assertThatThrownBy(() -> handoverService.handOver(request(3), "giriscisi"))
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining("stok çıkış");

        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getQuantity())
                .as("reddedilen istek stoğa dokunmamalı")
                .isEqualTo(40);
    }

    private com.warehouse.dto.HandoverContentsUpdateRequest edit(Long warehouseId, Object... stockAndQuantity) {
        com.warehouse.dto.HandoverContentsUpdateRequest request = new com.warehouse.dto.HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(warehouseId);
        request.setReason("Tezgâhta yanlış adet girildi");
        List<ServiceHandoverRequest.Item> items = new java.util.ArrayList<>();
        for (int i = 0; i < stockAndQuantity.length; i += 2) {
            Stock row = (Stock) stockAndQuantity[i];
            ServiceHandoverRequest.Item item = new ServiceHandoverRequest.Item();
            item.setStockId(row.getId());
            item.setProductId(row.getProduct().getId());
            item.setQuantity((Integer) stockAndQuantity[i + 1]);
            items.add(item);
        }
        request.setItems(items);
        return request;
    }

    private int onHand(Stock row) {
        return stockRepository.findById(row.getId()).orElseThrow().getQuantity();
    }

    @Test
    @DisplayName("Çıkış düzenlenince yalnızca fark stoğa yansır ve makbuz yeni basım olur")
    void editingContentsMovesOnlyTheDifference() {
        var result = handoverService.handOver(request(5), "admin");
        assertThat(onHand(stock)).isEqualTo(35);

        var edited = handoverService.editContents(result.transfer().getId(), edit(warehouse.getId(), stock, 3), "admin");

        assertThat(onHand(stock)).as("5 → 3: iki adet rafa geri dönmeli, beşi birden değil").isEqualTo(37);
        assertThat(edited.transfer().getTotalQuantity()).isEqualTo(3);
        assertThat(edited.receipt().getReceiptNo()).as("numara değişmez").isEqualTo(result.receipt().getReceiptNo());
        assertThat(edited.receipt().getRevision()).isEqualTo(result.receipt().getRevision() + 1);
        assertThat(edited.receipt().getItems()).singleElement()
                .extracting(com.warehouse.dto.DeliveryReceiptDto.ItemLine::getQuantity).isEqualTo(3);
        // Taraflar kâğıdın imzalandığı andaki hâliyle kalmalı.
        assertThat(edited.receipt().getHandoverToName()).isEqualTo(SERVICE_NAME);
    }

    @Test
    @DisplayName("Her düzenleme kim, ne zaman, neden ve önce/sonra kalemleriyle geçmişe yazılır")
    void editingContentsIsRecordedInHistory() {
        var result = handoverService.handOver(request(5), "admin");
        Long transferId = result.transfer().getId();
        assertThat(receiptService.revisions(transferId)).isEmpty();

        handoverService.editContents(transferId, edit(warehouse.getId(), stock, 3), "admin");
        var second = edit(warehouse.getId(), stock, 4);
        second.setReason("Sayımda bir adet daha çıktığı görüldü");
        var latest = handoverService.editContents(transferId, second, "admin");

        assertThat(latest.receipt().getEditCount()).isEqualTo(2);
        assertThat(latest.receipt().getLastEditedBy()).isEqualTo("admin");
        assertThat(latest.receipt().getLastEditedAt()).isNotNull();

        var history = receiptService.revisions(transferId);
        assertThat(history).hasSize(2);
        // En yenisi başta; "önce" bir önceki düzenlemenin "sonra"sı, yani elde dolaşan kâğıt.
        var newest = history.get(0);
        assertThat(newest.getRevision()).isEqualTo(latest.receipt().getRevision());
        assertThat(newest.getEditedBy()).isEqualTo("admin");
        assertThat(newest.getReason()).isEqualTo("Sayımda bir adet daha çıktığı görüldü");
        assertThat(newest.getItemsBefore()).singleElement()
                .extracting(com.warehouse.dto.DeliveryReceiptDto.ItemLine::getQuantity).isEqualTo(3);
        assertThat(newest.getItemsAfter()).singleElement()
                .extracting(com.warehouse.dto.DeliveryReceiptDto.ItemLine::getQuantity).isEqualTo(4);
        assertThat(history.get(1).getItemsBefore()).singleElement()
                .extracting(com.warehouse.dto.DeliveryReceiptDto.ItemLine::getQuantity).isEqualTo(5);
        assertThat(newest.getSourceWarehouseBefore()).isEqualTo("Merkez Depo");
        assertThat(newest.getSourceWarehouseAfter()).isEqualTo("Merkez Depo");
    }

    @Test
    @DisplayName("Çıkış deposu değişince mal eski depoya döner, yeni depodan düşer")
    void changingWarehouseMovesStockBetweenDepots() {
        Warehouse other = new Warehouse();
        other.setName("Bor Şube Depo");
        other.setLocation("Bor");
        other = warehouseRepository.save(other);
        Stock otherRow = new Stock();
        otherRow.setProduct(product);
        otherRow.setWarehouse(other);
        otherRow.setQuantity(10);
        otherRow = stockRepository.save(otherRow);

        var result = handoverService.handOver(request(4), "admin");
        var edited = handoverService.editContents(result.transfer().getId(), edit(other.getId(), otherRow, 4), "admin");

        assertThat(onHand(stock)).as("eski depo tam geri almalı").isEqualTo(40);
        assertThat(onHand(otherRow)).isEqualTo(6);
        assertThat(edited.receipt().getSourceWarehouseName()).isEqualTo("Bor Şube Depo");
        assertThat(edited.transfer().getSourceWarehouse().getId()).isEqualTo(other.getId());
    }

    @Test
    @DisplayName("Düzenleme stok yetmiyorsa onay ister ve o zamana kadar hiçbir şeyi değiştirmez")
    void editingBeyondAvailableStockAsksFirst() {
        var result = handoverService.handOver(request(5), "admin");

        assertThatThrownBy(() -> handoverService.editContents(
                result.transfer().getId(), edit(warehouse.getId(), stock, 100), "admin"))
                .isInstanceOf(StockShortageException.class);

        assertThat(onHand(stock)).isEqualTo(35);
    }

    @Test
    @DisplayName("Planlı çıkışta düzenleme rezervasyonu düzeltir, stoğa dokunmaz")
    void editingScheduledExitAdjustsReservation() {
        ServiceHandoverRequest planned = request(4);
        planned.setScheduledDeliveryAt(java.time.LocalDateTime.now().plusDays(2));
        var result = handoverService.handOver(planned, "admin");
        assertThat(stockRepository.findById(stock.getId()).orElseThrow().getReservedQuantity()).isEqualTo(4);

        handoverService.editContents(result.transfer().getId(), edit(warehouse.getId(), stock, 6), "admin");

        Stock row = stockRepository.findById(stock.getId()).orElseThrow();
        assertThat(row.getQuantity()).as("mal hâlâ depoda").isEqualTo(40);
        assertThat(row.getReservedQuantity()).isEqualTo(6);
    }

    @Test
    @DisplayName("Değişiklik olmayan düzenleme ve yönetici olmayan kullanıcı reddedilir")
    void noOpAndNonAdminEditsAreRefused() {
        var result = handoverService.handOver(request(2), "admin");
        Long id = result.transfer().getId();

        assertThatThrownBy(() -> handoverService.editContents(id, edit(warehouse.getId(), stock, 2), "admin"))
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining("değişiklik yok");

        loginAs("depocu", "STOCK_OUT");
        assertThatThrownBy(() -> handoverService.editContents(id, edit(warehouse.getId(), stock, 1), "depocu"))
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining("yönetici");
        assertThat(onHand(stock)).isEqualTo(38);
    }

    @Test
    @DisplayName("Normal transfer hâlâ şoför bilgisi olmadan oluşturulamaz")
    void ordinaryTransferStillRequiresACarrier() {
        // The carrier columns became nullable for the depot exit. This is the test that keeps
        // that from quietly becoming "the driver is optional everywhere".
        StockTransfer transfer = new StockTransfer();
        transfer.setSourceWarehouse(warehouse);
        transfer.setTransferType(TransferType.CUSTOMER_DELIVERY);
        transfer.setCustomerFullName("Ayşe Gültekin");
        transfer.setCustomerPhone("05559876543");
        transfer.setCustomerAddress("Kale Mah. No: 28 Niğde");

        com.warehouse.entity.StockTransferItem item = new com.warehouse.entity.StockTransferItem();
        item.setProduct(product);
        item.setQuantity(1);
        transfer.addItem(item);

        assertThatThrownBy(() -> transferService.createTransfer(transfer))
                .isInstanceOf(WarehouseManagementException.class);
    }
}
