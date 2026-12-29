# Günlük modülü tasarımı

Durum: onaylandı (28 Aralık 2026). Tarih: 28 Aralık 2026.
Ekran taslağı: [2026-12-28-gunluk-modulu-taslak.html](2026-12-28-gunluk-modulu-taslak.html) (tarayıcıda açılır, veriler örnektir).
Taslak ile bu belge çelişirse bu belge geçerlidir.

"(Karar)" ile işaretli maddeler istenmedi, tasarlarken verildi. Okurken özellikle bunlara bakın.

## Amaç

Mağazaların günlük gelir ve giderini tek tek yazmak ve üç soruya her an cevap vermek:

1. Bugün ne sattık, ne harcadık?
2. Para nerede: kasada mı, bankada mı bekliyor, hesaba geçti mi?
3. Kim, hangi mağazada, neyi yazdı?

### Hedefler
- Satış ve gider birkaç dokunuşla girilir, telefonda da rahat kullanılır.
- Kartla satışın hangi bankada beklediği ve bankanın toplu ödemesiyle kapanışı izlenir.
- Kasadan bankaya elden yatırılan nakit izlenir.
- Mağaza, kasa ve kişi bazında yetki verilir.

### Kapsam dışı (ilk sürüm)
- E-ticaret siparişlerinin otomatik gelmesi, stokla bağlantı
- Taksit planı, beklenen yatış tarihi tahmini
- Banka hesabı bağlantısı ve banka bakiyesi. Hesaptaki her hareket burada olmadığı için bakiye gösterilmez.
- Şirket kredi kartı borcu takibi, cari hesap, KDV, resmî muhasebe
- Excel çıktısı, fiş fotoğrafı, döviz

### Olursa başarısız sayılır
- Bankaya yatan paranın satışa ikinci kez eklenmesi
- Bir kişinin yetkisi olmayan mağazanın rakamını, toplamlar üzerinden bile, görmesi
- Bir kaydın iz bırakmadan kaybolması

## Değerlendirilen yollar

| Yol | Artısı | Eksisi |
|---|---|---|
| **Tek hareket defteri (seçilen)** | Kasa ve banka rakamları aynı kayıtlardan hesaplanır, birbirini tutar | Kuralları baştan doğru kurmak gerekir |
| Günlük toplam tablosu | Çabuk biter | Tek tek kayıt ve banka eşleştirmesi olmaz |
| Hazır ön muhasebe programına bağlanmak | Fatura ve cari hesap hazır gelir | Ekranlar bizim olmaz, dışarıya bağımlılık |

Tek hareket defteri önerildi. Kullanıcı, bankaya yatanların "taslaktaki gibi" iki türünü de istedi; taslak bu yola dayanır.

## Kavramlar

- **Mağaza:** Fiziksel satış noktası. Adı ve etkin olup olmadığı tutulur. Depolardan bağımsızdır (Karar).
- **Kasa:** Bir mağazaya bağlıdır. Adı, açılış nakdi, açılış tarihi ve etkinliği vardır. Açılış tarihinden önceye kayıt girilmez.
- **Banka:** Yönetilen liste (Ziraat Bankası, İş Bankası...). Aynı bankada birden fazla hesap ya da POS ayrılmaz (Karar).
- **Gider türü:** Yönetilen liste. Başlangıç: Kira, Maaş ve avans, Fatura, Nakliye, Yemek, Tedarikçi, Müşteri iadesi, Diğer.
- **Hareket:** Defterdeki tek satır.

Kullanılmış mağaza, kasa, banka ve gider türü silinmez, pasife alınır; eski kayıtlarda adı görünmeye devam eder.

### Hareket türleri

| Tür | Kasadaki nakit | Satış toplamı | Gider toplamı |
|---|---|---|---|
| Satış, nakit | artar | artar | |
| Satış, kredi kartı (banka seçilir) | | artar | |
| Satış, havale (banka seçilir) | | artar | |
| Gider, kasadan nakit | azalır | | artar |
| Gider, kart ya da havale (banka seçilir) | | | artar |
| Kasadan bankaya | azalır | | |
| Banka ödemesi | | | yalnızca banka kesintisi kadar artar |
| Kasa farkı | farka göre | | |
| Kasaya para koyma, kasadan para alma | artar ya da azalır | | |
| Kasalar arası aktarım | birinden düşer, diğerine eklenir | | |
| Devreden banka alacağı (banka seçilir) | | | |

- Her satış ve gider bir kasaya, dolayısıyla bir mağazaya aittir; kart ve havalede kasa yalnızca yeri belirtir.
- Tutar sıfırdan büyük, iki ondalıklı TL'dir. Yönü tür belirler. Tek istisna: banka ödemesinde hesaba geçen tutar sıfır olabilir.
- **Kasaya para koyma, kasadan para alma** (Karar): para üstü için konan ya da sahibin aldığı nakit. Açıklama zorunludur. Satış ya da gider sayılmaz. "Kayıt girer" yetkisi yeter.
- **Kasalar arası aktarım** (Karar): iki kasanın mağazasında da "Kayıt girer" yetkisi gerekir. Tek kayıttır, birlikte iptal edilir, iki kasanın kilidine de uyar.
- **Devreden banka alacağı** (Karar): modüle geçmeden önce yapılmış, parası henüz yatmamış kart satışları. Yalnızca yönetici, banka başına bir ya da birkaç satır olarak girer. Satışa eklenmez, mağazası yoktur; bekleyen listesinde görünür ve banka ödemesinde seçilir. İçinde devreden alacak olan ödemeyi yalnızca yönetici işler.
- Parçalı ödeme (yarısı nakit, yarısı kart) iki ayrı satış olarak girilir (Karar).
- Gün, Türkiye saatine göredir. İleri tarihli kayıt girilmez.

## Kurallar

### Banka ödemesi
1. Kartla satış girildiğinde "Bankada bekliyor" olur.
2. Banka para yatırınca bir bankanın bekleyen satışları seçilir, yattığı gün ve hesaba geçen tutar yazılır. Farklı mağazaların satışları aynı ödemede olabilir.
3. Seçilen satışlar "Yattı" olur. Bir satış yalnızca bir ödemede yer alır ve bölünmez. Bankalar taksitli satışın parasını da tek seferde yatırır (kullanıcı kararı, 28 Aralık 2026); taksit sayısı tutulmaz.
4. Banka müşteriye yapılan bir iadeyi bu ödemeden düştüyse "düşülen iade" alanına yazılır (Karar). `Satış toplamı = hesaba geçen + banka kesintisi + düşülen iade`. İade, "Müşteri iadesi" gideri olarak zaten girildiği için burada ikinci kez gider yazılmaz; form bunu hatırlatır.
5. Hesaba geçen ve kesinti sıfır olabilir, eksi olamaz. İade seçilen satışları aşarsa ödemeye başka bekleyen satışlar eklenir ya da iadenin kalanı sonraki ödemeye yazılır. Yattığı gün, seçilen en yeni satıştan önce olamaz.
6. Banka kesintisi, paranın yattığı günün gideridir. Mağazalara bölünmez, yalnızca "Tüm mağazalar" görünümünde yer alır (Karar).
7. Yanlış ödeme geri alınır: satışlar yeniden bekler, kesinti giderden çıkar, geri alma geçmişte kalır.
8. Aynı satışı iki kişi aynı anda işlerse ikincisi reddedilir ve sebebi söylenir.

### Kasadan bankaya
Kasada o gün itibarıyla olandan fazlası yatırılamaz. Nakit gider için de aynı kural geçerlidir (Karar).
Geçmişe dönük kayıt, düzeltme ya da iptal, sonraki herhangi bir günde kasayı eksiye düşürecekse reddedilir.

### Gün sonu
1. Kasa başına yapılır: olması gereken nakit gösterilir, sayılan tutar yazılır, fark o anda görünür.
2. Fark varsa "Kasa farkı" hareketi yazılır; ertesi gün sayılan tutardan başlar. Satışa ya da gidere eklenmez, ayrı görünür (Karar).
3. Kapanış, o kasanın o gün ve öncesindeki bütün kayıtlarını kilitler. Unutulmuş önceki günler de böylece kapanır.
4. Kapalı bir güne ait kart satışı yine de banka ödemesine bağlanabilir; satışın kendisi değişmez.
5. Yalnızca en son kapanış geri açılabilir ve sebep yazılır. Geri açınca kasa farkı kalkar. Bu, sonraki bir günde kasayı eksiye düşürecekse geri açma reddedilir ve önce hangi kaydın düzeltilmesi gerektiği söylenir. Kapatırken de aynı denetim yapılır.
6. Gün kapatmak zorunlu değildir.

### Açılış nakdi
Kasanın açılış nakdini ve tarihini kasada ilk kapanış yapılana kadar yalnızca yönetici düzeltebilir; değişiklik geçmişe yazılır. Sonrasında sabittir, fark "para koyma" ya da "para alma" ile düzeltilir (Karar). Kasayı yönetici pasife alır; içinde nakit varken alınamaz.

### Düzeltme ve iptal
- Kayıt silinmez, iptal edilir. İptal edilen toplamlara girmez, listede istenirse üstü çizili gösterilir.
- Her düzeltme ve iptal için kim, ne zaman ve önce/sonra değerleri saklanır ve kaydın penceresinde görünür. İptalde sebep zorunludur.
- "Yattı" olan satış, önce banka ödemesi geri alınmadan; kilitli gündeki kayıt, önce gün açılmadan değiştirilemez. Ekran sebebini söyler.
- İki kişi aynı kaydı değiştirirse sonraki kaydeden uyarılır, öncekinin üstüne yazılmaz.

## Yetkiler

Yönetici (ADMIN) her şeyi yapar. Diğerlerine **her mağaza için ayrı** seviye verilir:

| Seviye | Yapabildikleri |
|---|---|
| Erişim yok | Mağaza hiçbir listede ve toplamda görünmez |
| Görür | Kayıtları ve toplamları görür |
| Kayıt girer | Bugüne satış, gider ve kasadan bankaya yatırma ekler; o gün kendi girdiğini düzeltir ve iptal eder |
| Yönetir | Kilitli olmayan geçmiş günlere de girer, herkesin kaydını düzeltir, günü kapatır ve açar, o mağazaya kasa ekler |

- Mağaza, banka, gider türü ve yetkileri yalnızca yönetici düzenler.
- Banka ödemesini, içindeki **bütün** satışların mağazalarında "Yönetir" olan kişi işler ve geri alır. Ödemeyi, içindeki bütün mağazaları görebilen kişi görür. Diğerleri yalnızca kendi satışının "Yattı" olduğunu görür.
- "Tüm mağazalar", kişinin görebildiği mağazaların toplamıdır. Banka kesintisi toplamına yalnızca görebildiği ödemeler girer.
- Yalnızca Günlük kullanacak kişiler için yeni rol eklenir: **Günlük Kullanıcısı** (`FINANCE`). Depo ekranlarını görmez. Stok giriş ve çıkış rollerindeki kişilere de Günlük yetkisi verilebilir.
- Yetki sunucuda her istekte veritabanından okunur; ekranda gizlemek tek başına yeterli değildir. Yetkisi kaldırılan kişi yeniden giriş yapmasını beklemeden erişimini kaybeder.

## Ekranlar

Üst menüde Depo ve E-Ticaret'in yanına **Günlük** gelir. Yetkisi olmayan bu seçeneği görmez.

1. **Bugün:** Gün gezinme, mağaza seçimi, "Satış ekle" ve "Gider ekle". Satış, gider ve günün farkı; satışın ödeme şekline dağılımı. Solda gelir, sağda gider satırları. Altta kasalar (olması gereken nakit, "Say ve kapat", "Para koy", "Para al", "Aktar") ve bankaya yatanlar.
2. **Banka takibi:** Banka başına bekleyen toplam. Seçili bankanın bekleyen satışları ve yatan toplu ödemeleri (satış, kesinti tutarı ve oranı, hesaba geçen). Tarih filtresi.
3. **Giderler:** Seçili dönemde türlere göre dağılım ve ödeme listesi. Varsayılan dönem içinde bulunulan ay.
4. **Tüm hareketler:** Tarih aralığı, mağaza, kasa, tür, ödeme şekli, banka, gider türü, giren kişi ve metin araması. Toplamlar filtrenin tamamı içindir, yalnızca görünen sayfanın değil. Sayfalı liste.
5. **Mağazalar ve yetkiler:** Mağaza ve kasalar, bankalar, gider türleri, kişi ve mağaza yetki tablosu.

Kayıt penceresi: önce büyük tutar alanı, sonra ödeme şekli, gerekiyorsa banka, kasa ve açıklama. Son kullanılan kasa hatırlanır. Seçimin etkisi tek cümleyle yazılır ("Seçtiğiniz kasadaki nakitten düşer").

Görünüm: beyaz kartlar, sakin zemin, yeşil ve kırmızı yalnızca gelir ve gider rakamlarında, hizalı rakamlar. Projenin tasarım değişkenleri ve `frontend-ui-ux` kuralları geçerlidir; yalnızca açık tema. Dört hâl (yükleniyor, dolu, boş, hata) her ekranda bulunur. 390 px genişlikte sayfa yana kaymaz.

## Mevcut projeye etkisi

- Backend Spring Boot, frontend React; yeni kütüphane gerekmez. Mevcut son migration V118.
- Yeni rol `UserRole`, `RoleName` ve `JwtAuthenticationFilter` içindeki izinli rol listesine eklenmeli; sonuncusu unutulursa kullanıcı giriş yapar ama her istek reddedilir.
- `SecurityConfig` bilinmeyen `/api/admin/**` yollarını yalnızca ADMIN'e açar. Günlük yolları bundan önce tanımlanmalı, mağaza yetkisi serviste denetlenmeli.
- Frontend yönetici olmayanı `/stock` adresine yolluyor ve stok rollerini Depo alanına kilitliyor (`App.js`, `WorkspaceContext.js`, `Navbar.js`). Günlük Kullanıcısı `/gunluk` adresine gitmeli, Günlük yetkisi olan stok kullanıcısı iki alan arasında geçebilmeli.
- Kullanıcılar kalıcı siliniyor. Harekette giren kişinin adı metin olarak saklanmalı; silinen kullanıcının yetkileri silinmeli, kayıtları kalmalı.
- "Store" kodda e-ticaret mağazası demek. Yeni kodda karışmayacak ayrı bir ad kullanılmalı (öneri: `branch`).
- Testler migration çalıştırmıyor (Flyway kapalı). Migration ayrıca gerçek PostgreSQL'de doğrulanmalı.

## Doğru çalıştığının kanıtı

- Karttan 10.000 TL satış, 9.800 TL yatış: satış 10.000, gider 200, bekleyen 0. Geri alınca satış 10.000, gider 0, bekleyen 10.000.
- 1.000 TL açılış, 500 nakit satış, 200 nakit gider, 300 bankaya: kasada 1.000. 950 sayılıp kapanınca ertesi gün 950'den başlar.
- Yalnızca bir mağazaya yetkili kişi diğerinin kaydını listeyle, toplamla ya da kayıt numarasını doğrudan isteyerek göremez.
- Aynı satışın iki ödemeye aynı anda bağlanması engellenir.
- Kapalı güne ekleme, düzeltme ve iptal reddedilir.

## Uygulayana bırakılanlar

Tablo ve uç adları, sorgu biçimi, sayfa boyu, bileşen bölünmesi, çift gönderime karşı yöntem ve iş sırası.
