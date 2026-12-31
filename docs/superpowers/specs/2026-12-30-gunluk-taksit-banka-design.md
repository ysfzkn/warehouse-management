# Günlük: taksitli satış, banka hareketleri, kontrol işareti

Durum: uygulanıyor. Tarih: 30 Aralık 2026. Temel tasarım: [2026-12-28-gunluk-modulu-design.md](2026-12-28-gunluk-modulu-design.md).
Çelişirse bu belge geçerlidir; temel tasarımın değişmeyen bütün kuralları (yetki, kilit, iptal, eksiye düşmeme) sürer.
"(Karar)" istenmedi, tasarlarken verildi.

## Müşterinin istekleri ve karşılıkları

| İstek | Karşılık |
|---|---|
| Satışta müşteri adı soyadı | Satışta isteğe bağlı ad ve telefon; taksitlide ad zorunlu |
| Taksitli satış | Satışta dördüncü ödeme şekli "Taksitli": peşinat, taksit sayısı, ilk vade, düzenlenebilir plan |
| Taksit tahsilatı | "Taksitler" ekranı ve Bugün'deki "Taksit tahsil et" |
| Kartta kesilen komisyon ve net | Kart girişinde oran ya da tutarla kesinti, altında hesaba geçecek net |
| Bankalar arası virman | Banka ekranında "Virman" |
| Bankada havale ve ödeme | Banka ekranında "Havale geldi" ve "Ödeme yap" |
| Bankada IBAN | Bankanın IBAN'ı; doğrulanır, kopyalanır |
| Günlük kontrol tiki | Her satırda "kontrol edildi" kutusu, günün kaçta kaçının kontrol edildiği |
| Benzer kolaylıklar (Karar) | Geciken ve bugün vadesi gelen taksitler, WhatsApp hatırlatma, müşteri adı önerisi, banka hareket dökümü ve kayıtlara göre bakiye, eski (devreden) taksitler, vade değiştirme |

## Kurallar

### Tahsilat (2026-12-31)
"Taksitler" ekranının adı **Tahsilat** oldu (adresi aynı: `/gunluk/taksitler`). `INSTALMENT_COLLECTION` artık plansız da girilir: `planId` boşsa müşteri adı zorunludur, satışa eklenmez, kasa ve banka kuralları planlı tahsilatla aynıdır. Kayıt sonradan plana bağlanamaz ya da plandan ayrılamaz.

### Taksitli satış
1. `SALE` + `method = INSTALMENT`. **Satışın tamamı satış gününün satış toplamına yazılır.** Kasayı ve bankayı değiştirmez.
2. Tahsilat ayrı harekettir: `INSTALMENT_COLLECTION`. Satışa eklenmez (yoksa iki kez sayılır); nakitse kasaya girer, havaleyse hesaba geçmiştir, kartsa kart satışı gibi bankada bekler ve banka ödemesine bağlanır.
3. Peşinat, satışla aynı işlemde yazılan bir tahsilattır. Planda sırası 0, vadesi satış günü olan satırdır.
4. Plan satırlarının toplamı satış tutarına eşittir. En fazla 60 taksit. Vadeler satır sırasına göre artar (eşit olamaz), satış gününden önce olamaz.
5. Ödenen tutar satırlara bağlanmaz, **en eski vadeden başlayarak** dağıtılır; kısmi ve fazla (sonraki taksitlere sayılan) ödeme böylece çalışır. Kalandan fazlası tahsil edilemez.
6. Tahsilat, satışın mağazasını görebilen ve parayı alan kasada "Kayıt girer" yetkisi olan kişice girilir. Tarihi planın tarihinden önce olamaz.
7. Taksitli satışın tutarı, ödeme şekli düzeltilemez; başka ödeme şekli de taksitliye çevrilemez (iptal edilip yeniden girilir). Müşteri, açıklama, kasa ve tarih düzeltilebilir; tarih ilk tahsilattan ve ilk vadeden sonra olamaz.
8. Tahsilatı olan plan iptal edilemez; önce tahsilatlar iptal edilir. Tek istisna: yalnızca satışla birlikte yazılan peşinat varsa (sale ile aynı `created_at` ve kişi) satışla birlikte aynı sebeple iptal edilir. Peşinatın kendi kilidi varsa (gün kapalı, yattı) iptal reddedilir.
9. **Vade değiştirme:** ödenmemiş kısmın vadeleri ve tutarları değiştirilebilir, toplam aynı kalır. Gün kapalıyken de yapılır, çünkü para değişmez. Mağazada "Yönetir" gerekir. Geçmişe yazılır. Peşinat tahsilatı sonradan azaltılmış ya da iptal edilmişse peşinat satırı alınan paraya iner (hiç kalmadıysa silinir), eksik kısım taksitlere dağıtılır.
10. **Devreden taksit** (`OPENING_INSTALMENT`, Karar): modülden önceki taksitli satıştan kalan alacak. Satış sayılmaz; planı vardır, vadeleri geçmişte olabilir. Kasası (mağazası) vardır, "Yönetir" gerekir. Peşinatı yoktur.

### Kart kesintisi
1. Kart satışında ve kartla tahsilatta **beklenen kesinti** (`expectedCommission`) isteğe bağlı girilir. Bankanın kayıtlı oranı varsa kendiliğinden hesaplanır ve değiştirilebilir. 0 ≤ kesinti < tutar.
2. Gider **yalnızca para yatınca** yazılır (temel tasarım, Banka ödemesi 6). Beklenen kesinti hiçbir toplama girmez, yoksa kesinti iki kez gider yazılırdı. Ekran bunu söyler.
3. Banka ödemesi penceresinde "hesaba geçen", seçilenlerin netiyle dolu gelir ve gerçek tutarla değiştirilebilir.

### Banka
1. Bankada: ad, IBAN (TR, 26 karakter, mod 97), kart kesinti oranı (% 0–50, iki ondalık), ve yalnızca yöneticinin gördüğü başlangıç bakiyesi ile tarihi (ikisi birlikte dolu ya da boş; bakiye eksi olabilir).
2. **Virman** `BANK_TRANSFER`: çıkan `bankId`, giren `counterBankId`, aynı olamaz. Mağazası yoktur, yalnızca yönetici girer, düzeltir ve görür. Satış ya da gider değildir.
3. **Havale geldi** üç şeyden biridir: Satış (`SALE`+`TRANSFER`), Taksit tahsilatı (`INSTALMENT_COLLECTION`+`TRANSFER`) ya da Diğer (`BANK_IN`, satış sayılmaz, açıklama zorunlu).
4. **Ödeme yap** ikisinden biridir: Gider (`EXPENSE`+`BANK`; pencerede "Havale" de seçilebilir) ya da Diğer (`BANK_OUT`, gider sayılmaz, örneğin kredi kartı borcu; açıklama zorunlu).
5. `BANK_IN` ve `BANK_OUT` bir kasaya, dolayısıyla mağazaya bağlıdır (yetki için), "Kayıt girer" yeter, kasadaki nakdi değiştirmez.
6. **Hesap hareketleri.** Giren: havaleyle satış, havaleyle tahsilat, `BANK_SETTLEMENT` (hesaba geçen), `BANK_DEPOSIT`, `BANK_IN`, virmanın giren yanı. Çıkan: havaleyle ya da bankadan ödenen gider, `BANK_OUT`, virmanın çıkan yanı. Kartla gider hesaptan o gün çıkmaz, sayılmaz; kart borcu ödenince `BANK_OUT` girilir.
7. **Kayıtlara göre bakiye** = başlangıç bakiyesi + o tarihten (dahil) bugüne giren − çıkan. Yalnızca yöneticiye ve başlangıcı girilmişse. Eksi olabilir.

### Kontrol işareti
1. Her iptal edilmemiş hareket işaretlenebilir; kim ve ne zaman işaretlediği görünür. Mağazanın (aktarımda iki mağazanın da) "Yönetir" yetkilisi işaretler ve kaldırır; mağazasız satırları yönetici, banka ödemesini içindeki bütün mağazaları yöneten.
2. Kapalı günde de işaretlenir. Kayıt sonradan düzeltilirse ya da planın vadeleri veya tutarları değiştirilirse işaret kalkar.
3. İşaretleme kaydın sürümünü değiştirmez; istekteki sürüm eskiyse o satır işaretlenmez ("siz bakarken değişti").

### Müşteri bilgisi
Ad (en çok 120) ve telefon (en çok 20) yalnızca satışta, tahsilatta (plandan gelir, istekte gönderilmez) ve devreden taksitte bulunur. Aramada ad ve telefon da aranır. Öneri yalnızca kişinin gördüğü kayıtlardan gelir. Telefon ve ad loglara yazılmaz.

## Veri (V124)

- `banks`: `iban VARCHAR(34)`, `commission_rate NUMERIC(5,2)`, `opening_balance NUMERIC(14,2)`, `opening_date DATE`.
- `ledger_entries`: `counter_bank_id → banks`, `customer_name VARCHAR(120)`, `customer_phone VARCHAR(20)`, `expected_commission NUMERIC(14,2)` (NULL = girilmedi), `plan_id → ledger_entries` (tahsilatın planı), `checked_at TIMESTAMP`, `checked_by VARCHAR(100)`; `plan_id`, `counter_bank_id`, (`bank_id`,`entry_date`) dizinleri.
- `ledger_instalments`: `id`, `plan_id → ledger_entries`, `seq INT`, `due_date DATE`, `amount NUMERIC(14,2) > 0`, tekil (`plan_id`,`seq`).
- "Plan" ayrı tablo değildir: `SALE`+`INSTALMENT` ya da `OPENING_INSTALMENT` olan harekettir; `planId` onun kimliğidir.

## Sözleşme (`/api/admin/gunluk`)

Tutarlar sayı, tarihler `YYYY-MM-DD`. Yeni alanlar var olan DTO'lara eklenir, eskiler değişmez.

**Enum:** `LedgerPaymentMethod` += `INSTALMENT` (10 karakter) ve `BANK` ("Bankadan ödenen", yalnızca giderde; hesaba etkisi `TRANSFER` ile aynı). `LedgerEntryType` += `INSTALMENT_COLLECTION`, `OPENING_INSTALMENT`, `BANK_TRANSFER`, `BANK_IN`, `BANK_OUT`.

**LedgerEntryDto** += `counterBankId, counterBankName, customerName, customerPhone, expectedCommission (null olabilir), planId (tahsilatta planın, planın kendisinde kendi id'si, yoksa null), checkedAt, checkedBy, checkable (bool)`

**LedgerEntryRequest** += `counterBankId, customerName, customerPhone, expectedCommission, planId, downPayment, instalments`
- `downPayment`: `{amount, method: CASH|CARD|TRANSFER, bankId, expectedCommission}` ya da null
- `instalments`: `[{dueDate, amount}]` peşinat hariç. Yalnızca planlı kaydın girişinde; düzeltmede null gönderilir.
- `POST /entries` satırları: tahsilat için `{type: INSTALMENT_COLLECTION, planId, method, bankId, registerId, amount, date, description, expectedCommission}`.

**LedgerTotalsDto** += `instalmentSales` (satışa dahil), `collections, cashCollections, cardCollections, transferCollections` (satışa dahil değil).

**DayViewDto** += `collections: [LedgerEntryDto]`, `checks: {total, checked}`, `dueInstalments: {overdueCount, overdueAmount, todayCount, todayAmount}` (bugüne göre, seçili mağaza süzgeciyle; sayı plan sayısıdır). `transfers` yeni `BANK_*` türlerini de taşır. `OPENING_INSTALMENT` günde görünmez.

**LedgerFilter** += `unchecked` (bool). `bankId` virmanın iki yanında da aranır.

**LedgerSetupDto.banks**: `BankDto {id, name, active, iban, commissionRate, openingBalance, openingDate}`; son ikisi yönetici değilse null.
`POST/PUT /banks` gövdesi `{name, active, iban, commissionRate, openingBalance, openingDate}`. IBAN boşluklu gelebilir, boşluksuz saklanır. `PUT` alanların tamamını yazar (`active` null ise değişmez).

**Kontrol:** `POST /entries/check` `{checked: bool, entries: [{id, version}]}` (en çok 500) → `{updated: [LedgerEntryDto], skipped: [id]}`. Görünmeyen id tüm isteği 404 yapar, yetkisiz 403; sürümü eski ya da iptal edilmiş satır `skipped`.

**Müşteri önerisi:** `GET /customers?q=` (en az 2 harf, en çok 8) → `[{name, phone}]`.

**Planlar:** `GET /plans?state=OVERDUE|DUE|OPEN|CLOSED|ALL&q=&branchId=&page=&size=` → `PagedResponse<PlanRowDto>`, `metadata.totals = {receivable, overdue, dueThisMonth, openCount, overdueCount}` (state ve q'dan bağımsız, branchId'ye bağlı).
`DUE`: gecikmiş ya da önümüzdeki 7 gün içinde vadesi gelen. Sıra: sonraki vadeye göre eskiden yeniye; kapananlar yeniden eskiye. İptal edilmiş plan listelenmez.
- `PlanRowDto {planId, type, date, customerName, customerPhone, description, branchId, branchName, total, collected, remaining, instalmentCount, paidCount, nextDueDate, nextDueAmount (o satırın kalanı), overdueAmount, overdueDays}`

`GET /plans/{id}` → `PlanDetailDto {entry: LedgerEntryDto, row: PlanRowDto, instalments: [{seq, dueDate, amount, paid, state: PAID|PARTIAL|OVERDUE|WAITING}], collections: [LedgerEntryDto], collectable, reschedulable}` (kısmi ve vadesi geçmişse `OVERDUE`; `collections` kişinin görmediği mağazadan olanı da toplama katar ama satırını vermez).
`PUT /plans/{id}/instalments` `{version, instalments: [{dueDate, amount}]}`: tam planı (peşinat satırı hariç) gönderir, toplam = plan toplamı − min(peşinat satırı, tahsil edilen); sunucu peşinat satırını bu tutara indirir, 0 ise siler. Tamamen ödenmiş satırlar değiştirilemez (aynı sıra, vade ve tutarla gelmelidir); kısmi ödenmiş satır, ödenen kısımdan küçük olamaz. Yanıt `PlanDetailDto`. Kaydın sürümü artar.

**Banka hareketleri:** `GET /banks/{id}/movements?from=&to=&page=&size=` → `PagedResponse<{entry: LedgerEntryDto, direction: IN|OUT}>`, `metadata.totals = {in, out, balance, openingDate}`; `balance` bugünkü bakiyedir, yönetici değilse ya da başlangıç yoksa null. Kişinin görebildiği satırlar.

**Bekleyen (`GET /pending`)**: kartla tahsilatlar da gelir; `PendingBankDto` += `expectedNet` (kesintisi girilmemiş satır tutarıyla sayılır).

## Kilit sırası
Kasalar (id sırası) → plan satırı → diğer hareketler (id sırası; plan da bir hareket olduğundan tek sıralı liste). Tahsilat girişi, iptali, düzeltmesi, plan iptali ve vade değişimi planı kilitler; aynı anda iki tahsilat kalanı aşamaz.

## Ekranlar
1. **Satış penceresi:** tutar, ödeme şekli (Nakit, Kredi kartı, Havale, Taksitli), müşteri. Kartta banka, kesinti (% ya da ₺) ve "Hesaba geçecek". Havalede bankanın IBAN'ı ve Kopyala. Taksitlide peşinat, taksit sayısı düğmeleri (2, 3, 6, 9, 12, diğer), ilk vade ve açılıp düzenlenebilen plan; kuruş farkı son taksite eklenir. Ay sonu vadesi (31) kısa ayda ayın son gününe gelir, sonraki ay yine 31'e döner.
2. **Bugün:** Taksit tahsilatı ayrı kartta; özet şeridinde ayrıca yazar. Vadesi gelen/geciken varsa üstte tek satırlık bağlantı. Her satırda kontrol kutusu, başlıkta "12 kaydın 9'u kontrol edildi" ve "Hepsini işaretle".
3. **Taksitler** (`/gunluk/taksitler`): üstte Toplam alacak, Gecikmiş, Bu ay beklenen; süzgeçler Gecikenler, Yaklaşanlar, Açık, Kapanan; arama. Satırda "Tahsil et". Satır açılınca plan, tahsilatlar, "WhatsApp'tan hatırlat" (telefon varsa; mesajı kişi kendisi gönderir), "Vadeleri değiştir".
4. **Banka** (menü adı "Bankalar"): banka kartında bekleyen ve (yöneticiye) bakiye, IBAN; sekmeler "Bekleyen kart parası" ve "Hesap hareketleri"; düğmeler "Havale geldi", "Ödeme yap", "Virman".
5. **Mağazalar ve yetkiler:** bankanın penceresinde yeni alanlar.

**Renk (müşteri isteği):** satış mavi (`gunluk-sale`), giren para yeşil (`gunluk-in`), çıkan para kırmızı (`gunluk-out`); `utils/ledgerTones.js` tek kaynaktır. Temel tasarımdaki "yalnızca gelir ve gider" kuralının yerine geçer. Yer değiştiren para renksizdir. Hesap hareketlerinde renk yöne göredir (IN yeşil, OUT kırmızı). Çıkan tutar eksiyle yazılır; renk tek başına anlam taşımaz.

Görünüm kuralları temel tasarımdaki gibidir: açık tema, tasarım değişkenleri, dört hâl, 390 px'te yana kaymama, dokunma alanı en az 44 px (telefonda), metinler "siz".

## Ek: kasa yalnızca nakitte, geçmişi düzeltme ve işlem kayıtları (müşteri isteği)
- **Kasa:** yalnızca nakdi değiştiren harekette, taksitli satışta ve devreden taksitte vardır (`LedgerEntry.usesRegister`). Kart, havale ve hesap hareketi `branch_id` taşır; kasa kapanışı onları kilitlemez. Eski kart satırlarındaki `register_id` durur ama sayılmaz.
- **Geçmiş kayıt:** kapalı günün kaydını MANAGE yetkisi olan düzeltir ve siler. Sayılan nakit gerçektir, değişmez; o günün olması gereken tutarı ve kasa farkı yeniden hesaplanır, sonraki kapanışlar etkilenmez. Kapalı güne yeni nakit girilmez. Bankanın ödediği kart satışı, ödeme geri alınmadan değişmez.
- **Silme:** ekranda "sil", veride `cancelled_at`; satır durur.
- **İşlem kayıtları** (`/gunluk/kayitlar`, `GET /audit`, `GET /audit/people`): `ledger_history` üstünden hareketler ve gün kapanışları. Yalnızca MANAGE, yalnızca yönettiği mağazalar. V125 eski girişlerin ve kapanışların ilk satırını da ekler.

## Kanıt
- 12.000 taksitli satış, 2.000 nakit peşinat, 5 taksit: satış 12.000, kasa +2.000, tahsilat 2.000, kalan 10.000. 3.000 tahsilat: ilk taksit ödendi, ikincinin 1.000'i. 10.000 tahsilat reddedilir.
- Kart 10.000, kesinti 200: o gün gider 0; ödeme penceresi 9.800 önerir; yatınca gider 200.
- Virman 5.000: bir bankada −5.000, ötekinde +5.000; satış, gider ve kasa değişmez; yönetici olmayan göremez.
- Aynı plana aynı anda gelen iki tahsilat kalanı aşamaz.
- İşaretli kayıt düzeltilince işaret kalkar; eski sürümle işaretlenemez.
- Yalnızca bir mağazayı gören kişi diğerinin planını, müşteri önerisini, hesap hareketini ve toplamını göremez.
