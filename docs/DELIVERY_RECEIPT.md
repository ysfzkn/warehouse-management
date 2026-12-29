# Teslimat Makbuzu

Müşteriye çıkan sevkiyatlarda şoförün elinde götürdüğü, karşı tarafın imzaladığı ve
firmaya geri getirdiği kâğıdın sistemdeki karşılığı.

---

## 1. Akış

```
Sevkiyat oluştur
      │
      ▼
Makbuz Düzenle ──────► PDF / Yazdır  ──► şoför iki nüsha götürür
   (TM-2026-000001)                        (firma + müşteri)
      │                                          │
      │                                    müşteri imzalar
      │                                          │
      ▼                                          ▼
Teslimatı Onayla ◄──────────────────  İmzalı Nüsha Yükle
 (teslim alan, tarih)                  (fotoğraf veya PDF)
```

Ekranlar:

| Nerede | Ne yapılır |
|---|---|
| Stok Yönetimi → Transfer Geçmişi → satır | Makbuz varsa **tek tıkla PDF iner**; yoksa detay açılır |
| Aynı liste → seçim → **Makbuzları İndir** | Seçili sevkiyatların makbuzları **tek PDF** |
| Transfer detayı → Teslimat Makbuzu paneli | Düzenle, yazdır, indir, yeniden bas, teslim onayı, imzalı nüsha yükle |
| Teslimat Makbuzları (admin) | Arşiv: altı görünüm kartı (planlı / bugün / gecikmiş / imzalı nüsha / taşıyıcı bekleyen), belge tipi — plan — tarih alanı filtreleri, toplu PDF |

Satırdaki **Makbuz** düğmesinin köşesindeki nokta imzalı nüsha durumunu gösterir:
yeşil = geldi, sarı = bekleniyor.

---

## 1b. Geriye dönük makbuz

Makbuz **istendiği zaman**, geçmiş sevkiyatlar için de kesilebilir. Tek engel iptal
edilmiş sevkiyatlar; `PENDING`, `IN_TRANSIT` ve `COMPLETED` hepsi uygundur.

Geriye dönük kullanım için iki nokta özellikle ele alındı:

- **Teslim tarihi sevkiyattan gelir.** Tamamlanmış bir sevkiyata sonradan makbuz
  kesilince teslim tarihi `completed_date`'ten önerilir. Aksi hâlde form bugünü
  önerirdi ve malın ne zaman el değiştirdiğini kaydetmek için var olan belge yanlış
  tarihle imzalanırdı. Durum yine `ISSUED` kalır — teslim alanın kim olduğu hâlâ
  bilinmediği için otomatik `DELIVERED` sayılmaz.
- **Eski tek ürünlü transferler.** Çok kalemli modelden önce oluşturulmuş kayıtlarda
  ürün transfer satırının kendisinde durur; makbuz bunları da listeler, kalem tablosu
  boş çıkmaz. Geriye dönük evrak tamamlarken en çok karşılaşılan kayıt tipi budur.

Toplu **basım** (seçili sevkiyatların makbuzlarını tek PDF olarak indirme) var; toplu
**kesme** yok — makbuzlar tek tek düzenlenir.

---

## 1c. İleri tarihli teslimat

Depo çıkış makbuzu bugün kesilip mal ileri bir tarihte teslim edilebilir. O durumda mal
**rezerve** edilir, stok **teslimat kapatıldığında** düşer ve teslimden bir gün önce ile
teslim günü hatırlatma gönderilir. Kâğıt da farklı basılır: başlığın yanında **PLANLI
TESLİMAT** rozeti, ayrı bir *Planlanan Teslim* satırı ve "teslim alınmıştır" demeyen bir
kapanış paragrafı.

Ayrıntılar: [Planlı (İleri Tarihli) Teslimat](SCHEDULED_DELIVERY.md)

---

## 1d. Elle fiş

Sistem kapalıyken ya da sahada elle yazılan fiş sonradan makbuza çevrilir. Depo Çıkış Makbuzu formundaki
**"Bu çıkış için elle fiş yazılmıştı"** kutusu işaretlenince:

- **Fiş No** zorunlu olur. Aynı depoda aynı numara ikinci kez girilemez; boşluk, noktalama ve büyük/küçük
  harf farkı sayılmaz. Farklı koçanlarda aynı numara varsa seri de yazılır. Hata, ilk makbuzun numarasını,
  tarihini ve müşterisini gösterir. İptal edilen ya da silinen makbuzun numarası yeniden kullanılabilir.
- **Çıkış Tarihi** boşalır ve fişten girilir. Saat yoksa günün başı yazılır, yoksa aynı gün yapılan stok
  düzeltmesi sorulmaz.
- **İleri tarihli teslimat** kapanır; mal zaten çıkmıştır.

Fiş girilene kadar stok başka yoldan düzelmiş olabilir. O zaman mal ikinci kez düşmesin diye:

| Durum | Formda | Stok |
|---|---|---|
| Fiş tarihinden sonra "Stok çıkar" ya da Excel ile değişmiş | Kalemin altında tarih, eski → yeni miktar ve kullanıcı yazar. **Stoktan düş** ya da **yalnızca makbuza yaz** seçilir; hazır seçim yoktur | Seçime göre |
| Siparişi panelden teslim edilmiş | Teslim edilmiş siparişler de listelenir. Seçilince "yalnızca makbuza yaz" işaretli ve kilitli gelir | Düşmez, teslimde düşmüştü |
| Siparişten fazla adet yazılmış | Yalnızca kalan adet sorulur | Fazlası düşer |

Emanet depoda da böyledir: satırda mal kalmamış olsa bile ürün fişe eklenir. Stoktan düşecek adet
satırda kalanı aşıyorsa kayıt durur; emanet mal eksiye düşmez.

Yalnızca makbuza yazılan kalem silinince stoğa geri eklenmez, adedi düzeltilince stok değişmez. İadesi
girilirse stoğa eklenir, çünkü mal gerçekten geri gelmiştir.

**Düzeltme (yönetici):** Yanlış yazılan numara "İçeriği Düzenle" ile düzeltilir. İadesi olan makbuzda
kalemler kilitlidir ama numara yine düzeltilir. Numara silinemez. Düzeltmede eklenen adet için de stok
seçimi sorulur; eski adet ilk seçimini korur. Eski ve yeni numara düzeltme geçmişinde yazar.

Numara basılan makbuzda, makbuz ayrıntısında ve arşivde görünür; arşiv aramasında bulunur.

---

## 2. Neden alanlar kopyalanıyor

`delivery_receipts` tablosundaki müşteri, şoför, plaka ve kalem bilgileri
`stock_transfers`'ta zaten var ama makbuza **kopyalanır**. Sebep: makbuz basıldıktan
sonra transferde şoför değişirse ya da adres düzeltilirse, imzalanan kâğıtla sistemdeki
kayıt birbirini tutmaz hâle gelir — ve anlaşmazlıkta geçerli olan imzalanan kâğıttır.

Makbuz basıldığı andaki gerçeği dondurur. Düzeltme gerekiyorsa **Yeniden Bas**:
numara aynı kalır, `revision` artar, yeni değerlerle yeni bir kâğıt çıkar. İki farklı
numaralı kâğıdın dolaşıma girmesi böylece engellenir.

---

## 3. PDF üretimi

Tek Thymeleaf şablonu (`templates/receipt/delivery-receipt.html`) iki çıktı verir:

- **Yazdırılabilir HTML** — `GET .../receipt/print`, tarayıcıda `Ctrl+P`
- **PDF** — aynı HTML, openhtmltopdf ile render edilir

Kaynak tek olduğu için ekranda görünen ile arşivlenen belge ayrışamaz.

### Dikkat edilecek iki nokta

**Font.** `src/main/resources/fonts/NotoSans-*.ttf` zorunlu. PDFBox'ın yerleşik
Helvetica'sı WinAnsi'dir ve `ı ğ ş İ Ğ Ş` harflerini içermez — "Işık Mobilya" ya "Isik"
diye ya da boş kutu olarak basılırdı. Prod imajı (`eclipse-temurin:21-jre-alpine`) hiç
font içermediği için font uygulamayla birlikte gelmek zorunda.
`DeliveryReceiptServiceTest.pdfContainsTurkishCharacters` PDF'ten metni geri çıkarıp
kontrol eder; font kaldırılırsa test kırmızı olur.

**Logo.** Antetteki logo `site_logo` ayarından okunur ve PDF'e **data URI olarak
gömülür** — dışarıdan çekilseydi her PDF üretimi sunucudan giden bir HTTP isteğine
dönerdi. Medya tipi dosya adından değil **baytlardan** tespit edilir: içerik doğrulaması
eklenmeden önce yüklenen logolar çoğunlukla `.png` yolunda duran JPEG baytlarıdır
(production'daki logo şu an tam olarak böyle). Tarayıcı bunu sniff'leyip geçiyor ama
`data:image/png` altına JPEG gömmek PDF'te logoyu **sessizce yok eder**.
`logoIsEmbeddedEvenWhenTheExtensionLies` testi bu durumu sabitler.

PDFBox yalnızca JPEG ve PNG gömebilir. **WebP logo** sitede kusursuz görünüp makbuzun
antetini boş bırakıyordu — yine hatasız, sadece logosuz. Gömmeden önce PNG'ye
çevriliyor (ImageIO WebP'yi twelvemonkeys eklentisiyle okuyabiliyor).
`webpLogoIsTranscodedForThePdf` bunu sabitler.

Antet kutusu geniş lockup logolar için 74×26 mm; ~700×300 px ve üzeri bir görsel
baskıda net çıkar.

**CSS.** openhtmltopdf **flexbox ve grid desteklemez**. Yerleşim bilerek tablo ile
kurulmuştur. Şablonu "modernleştirmeden" önce PDF çıktısına bakın: ekranda düzgün
görünen flex kutular PDF'te üst üste biner. `height` de td üzerinde yok sayılır,
bunun yerine `padding` kullanılır.

### Şablonu gözle kontrol etme

```bash
mvn test -Dtest=ReceiptPreviewDumpTest -Dreceipt.dump=target/receipt-preview
```

Dolu bir makbuzu `makbuz.pdf`, `makbuz.html` ve sayfa başına PNG olarak yazar.
Normal test koşusunda çalışmaz (`@EnabledIfSystemProperty`).

---

## 4. Güvenlik

- **İmzalı nüsha görüntüleme** (`/api/admin/delivery-receipts/attachments/{id}/view`)
  oturum istemez, çünkü panel bunları `<img>`/`<iframe>` içinde gösteriyor ve bu
  elemanlar Bearer token gönderemez. Yetki URL'nin kendisindedir: sunucunun o ek için
  ürettiği, süresi dolan HMAC imzası (`SignedUrlService`). İmza olmadan sıralı id ile
  bütün müşterilerin imzalı teslimat belgeleri taranabilirdi.
- **Yükleme** `Content-Type` başlığına güvenmez; dosya magic byte ile tanınır, saklanan
  uzantı ve geri servis edilen content-type tespitten türetilir. `.png` adı verilmiş bir
  HTML dosyası reddedilir.
- **Yazdırılabilir HTML** imzalı URL ile değil, kimlik doğrulamalı XHR ile alınır ve
  yeni pencereye yazılır. Aksi hâlde müşteri adı ve adresi içeren çalışan bir bağlantı
  tarayıcı geçmişine ve panoya düşerdi.
- **Rol ayrımı**: makbuz basma/yükleme `/api/admin/stock-transfers/**` altında olduğu
  için depo rollerine (STOCK_IN / STOCK_OUT) açıktır — sahadaki iş budur. Arşiv listesi
  ve ek silme `/api/admin/delivery-receipts/**` altındadır ve yalnızca ADMIN'e açıktır.

---

## 5. Denetim kaydı

Kâğıdın hayat döngüsünün tamamı `audit_logs`'a yazılır:

| Aksiyon | Ne zaman |
|---|---|
| `RECEIPT_ISSUE` | makbuz ilk kez düzenlendi |
| `RECEIPT_REISSUE` | yeniden basıldı (revizyon arttı) |
| `RECEIPT_DOWNLOAD` | PDF indirildi (tekil veya toplu) |
| `RECEIPT_DELIVERY_CONFIRM` | teslim alan ve tarih kaydedildi |
| `RECEIPT_ATTACHMENT_UPLOAD` | imzalı nüsha yüklendi |
| `RECEIPT_ATTACHMENT_DELETE` | imzalı nüsha silindi |

---

İçerik ve fiş no düzeltmesi `TRANSFER_UPDATE` olarak yazılır; ayrıntısı makbuzun düzeltme geçmişindedir.

---

## 6. Uçlar

| Metot | Yol | Rol |
|---|---|---|
| POST | `/api/admin/stock-transfers/service-handover` (`paperSlipNo`, kalemde `stockDecision`) | ADMIN + STOCK_OUT |
| POST | `/api/admin/stock-transfers/slip-corrections` | ADMIN + STOCK_OUT |
| POST | `/api/admin/stock-transfers/order-suggestions` (`includeDelivered`) | ADMIN + STOCK_OUT |
| PUT | `/api/admin/stock-transfers/{id}/handover-contents` (`paperSlipNo`) | ADMIN |
| POST | `/api/admin/stock-transfers/{id}/receipt` | depo + admin |
| GET | `/api/admin/stock-transfers/{id}/receipt` | depo + admin |
| GET | `/api/admin/stock-transfers/{id}/receipt/print` | depo + admin |
| GET | `/api/admin/stock-transfers/{id}/receipt/pdf` | depo + admin |
| POST | `/api/admin/stock-transfers/{id}/receipt/confirm` | depo + admin |
| POST | `/api/admin/stock-transfers/{id}/scheduled-delivery/complete` | ADMIN + STOCK_OUT |
| PUT | `/api/admin/stock-transfers/{id}/scheduled-delivery` | ADMIN + STOCK_OUT |
| POST | `/api/admin/stock-transfers/{id}/receipt/attachments` | depo + admin |
| POST | `/api/admin/stock-transfers/receipts/by-transfers` | depo + admin |
| POST | `/api/admin/stock-transfers/receipts/bulk-pdf` | depo + admin |
| GET | `/api/admin/delivery-receipts` | ADMIN |
| GET | `/api/admin/delivery-receipts?kind=&plan=&carrierPending=&dateField=&sort=` | ADMIN |
| GET | `/api/admin/delivery-receipts/stats` | ADMIN |
| DELETE | `/api/admin/delivery-receipts/attachments/{id}` | ADMIN |
| GET | `/api/admin/delivery-receipts/attachments/{id}/view` | imzalı URL |
