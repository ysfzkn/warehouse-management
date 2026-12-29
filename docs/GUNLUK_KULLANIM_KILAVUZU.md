# Günlük kullanım kılavuzu

Günlük, mağazalarınızın satışlarını, giderlerini ve kasadaki parayı yazdığınız defterdir. Üst menüdeki **Günlük** düğmesiyle açılır. İçinde şu ekranlar vardır: **Bugün**, **Banka takibi**, **Giderler**, **Tüm hareketler**, **Mağazalar ve yetkiler**. Son ekranı yalnızca yönetici ve bir mağazada "Yönetir" yetkisi olan kişiler görür.

## 1. İlk kurulum

Kurulumu yönetici, **Mağazalar ve yetkiler** ekranında bu sırayla yapar.

1. **Mağaza:** "Mağaza ekle"ye basın, adını yazın, kaydedin.
2. **Kasa:** Mağazanın kartında "Kasa ekle"ye basın.
   - **Açılış nakdi:** Açılış günü kasada bulunan para. Kasa boşsa boş bırakın.
   - **Açılış tarihi:** Bu tarihten önceye kayıt girilemez.
   - Yönetici bu ikisini, o kasada ilk kez gün kapatılana kadar düzeltebilir.
3. **Banka:** "Bankalar" listesine bakın. Ziraat Bankası ve İş Bankası hazır gelir. Başka bankanız varsa "Banka ekle"ye basın.
4. **Devreden alacak:** Günlük'ten önce kartla sattığınız ama parası henüz yatmamış satışlar varsa, bankanın yanındaki "Devreden alacak ekle"ye basın. Tutarı ve satışların yapıldığı günü yazın. Bu tutar satış toplamına eklenmez, yalnızca bankada bekleyen para olarak görünür.
5. **Yetki:** "Kim neyi yapabilir" tablosunda her kişiye, her mağaza için ayrı yetki seçin. Seçiminiz hemen kaydedilir.

Kişi tabloda yoksa önce kullanıcı ekleyin: üst menüde **Ayarlar**, **Yönetici Ayarları**, **Kullanıcılar**, "Yeni Kullanıcı". Yalnızca Günlük'ü kullanacak kişiye "Günlük Kullanıcısı" yetkisini seçin. Sonra tabloya dönüp mağaza yetkisini verin; vermezseniz kişi hiçbir mağazayı göremez.

| Yetki | Neler yapabilir |
|---|---|
| Erişim yok | Mağazayı hiçbir listede ve toplamda görmez. |
| Görür | Kayıtlara ve toplamlara bakar, kayıt giremez. |
| Kayıt girer | Bugüne satış, gider ve kasa hareketi ekler. Kendi girdiği kaydı yalnızca aynı gün düzeltir ya da iptal eder. |
| Yönetir | Geçmiş günlere de girer, herkesin kaydını düzeltir, günü kapatır ve açar, bankadan yatan parayı işler, kasa ekler. |

Yönetici her mağazada yetkilidir, bu yüzden tabloda yer almaz. Mağaza, banka, gider türü ve yetkileri yalnızca yönetici düzenler.

## 2. Her gün

**Bugün** ekranını açın. Birden çok mağaza görüyorsanız üstten mağaza seçebilir ya da "Tüm mağazalar"da kalabilirsiniz.

**Satış girmek için** "Satış ekle"ye basın. Tutarı yazın, nasıl ödendiğini ve kasayı seçin, kaydedin.
- **Nakit:** Kasadaki paraya eklenir.
- **Kredi kartı:** Bankayı seçin. Banka ödeyene kadar "Bankada bekliyor" görünür.
- **Havale:** Bankayı seçin. Para hesaba geçmiş sayılır.
- Müşteri yarısını nakit, yarısını kartla ödediyse iki ayrı satış girin.

**Gider girmek için** "Gider ekle"ye basın. Tutarı yazın, ne için olduğunu (kira, yemek, fatura gibi) ve nereden ödendiğini seçin. "Kasadan nakit" seçerseniz kasadaki para azalır. Kart ya da havalede kasa değişmez.

**Kasadaki parayla ilgili diğer işler** "Kasalar" bölümünde, her kasanın yanındadır. Hiçbiri satış ya da gider sayılmaz.
- **Para koy:** Örneğin para üstü için kasaya para koyduğunuzda. Açıklama zorunludur.
- **Para al:** Kasadan para aldığınızda. Açıklama zorunludur.
- **Aktar:** Bir kasadan diğerine para geçirdiğinizde. Kayıt girebileceğiniz en az iki açık kasa varsa görünür.
- **Bankaya yatır:** Kasadaki nakdi bankaya elden yatırdığınızda.

Kasada olandan fazlasını harcayamaz, alamaz ya da yatıramazsınız.

**Düzeltmek ya da iptal etmek için** kaydın üstüne basın. Değişikliği yazıp kaydedin ya da "Kaydı iptal et"e basıp sebebini yazın. Kayıt silinmez; kimin neyi değiştirdiği kaydın altında görünür.

**Başka bir güne bakmak için** tarihin yanındaki oklara basın. "Bugüne dön" sizi bugüne getirir.

## 3. Banka kart paranızı yatırınca

1. **Banka takibi** ekranını açın ve bankayı seçin.
2. Yatan paranın içindeki satışları işaretleyin.
3. "Yatan parayı işle"ye basın.
4. **Hesaba geçen tutar** alanına banka hareketinizde görünen tutarı, **Yattığı gün** alanına günü yazın.
5. Banka bir müşterinin iadesini bu paradan kestiyse **Düşülen iade** alanına yazın. Bu tutar burada gidere yazılmaz; henüz girmediyseniz "Müşteri iadesi" gideri olarak ayrıca ekleyin.
6. Banka kesintisini ekranda kontrol edip kaydedin.

Örnek: 10.000 TL satış seçtiniz, hesaba 9.800 TL geçti. Satışlar "Yattı" olur, 200 TL banka kesintisi gidere yazılır. Satış toplamınız değişmez.

**Yanlış işlediyseniz** aynı ekranda aşağıdaki "yatan toplu ödemeler" listesinden ödemenin gününe basın, "Ödemeyi geri al"a basıp sebebini yazın. Satışlar yeniden bekler, kesinti giderden çıkar. Liste son 30 günü gösterir; daha eskisi için tarihleri değiştirin.

Bu işlemler için ödemenin içindeki bütün satışların mağazalarında "Yönetir" yetkisi gerekir. İçinde devreden alacak varsa yalnızca yönetici yapabilir.

## 4. Gün sonu

1. **Bugün** ekranında, "Kasalar" bölümünde kasanın yanındaki "Say ve kapat"a basın.
2. Kasadaki parayı sayıp yazın. Ekran hemen "Kasa tam" der ya da ne kadar eksik veya fazla olduğunu gösterir.
3. "Kasayı kapat"a basın.

Fark varsa "Kasa farkı" olarak ayrıca yazılır, satışa ya da gidere eklenmez. Ertesi gün saydığınız tutardan başlar.

Kapanınca o kasanın o günkü **ve daha önceki** kayıtları kilitlenir. Yanlışlık varsa "Günü aç"a basıp sebebini yazın. Yalnızca en son kapanan gün açılabilir. Açınca kasa farkı da kalkar; düzeltmeden sonra yeniden sayıp kapatın.

Günü kapatmak ve açmak için "Yönetir" yetkisi gerekir. Her gün kapatmak zorunlu değildir.

## 5. Giderler ve Tüm hareketler

**Giderler** ekranı bu ay neye ne kadar harcadığınızı ve gider kayıtlarını gösterir. Başka bir dönem için "Geçen ay" ya da "Bu yıl"a basın, isterseniz başlangıç ve bitiş tarihini kendiniz yazın. "Bu ay" sizi geri getirir. Buradan da "Gider ekle" ile gider girebilirsiniz.

**Tüm hareketler** ekranında bütün kayıtları ararsınız. Açıklama, gider türü ya da kişi adı yazabilir; tür, tarih, mağaza, kasa, ödeme şekli, banka, gider türü ve giren kişiye göre süzebilirsiniz. Telefonda bunların bir kısmı "Diğer filtreler" düğmesinin altındadır. Üstteki toplamlar yalnızca görünen sayfanın değil, bulunan bütün kayıtlarındır. "Temizle" bütün filtreleri kaldırır.

## 6. Sık sorulanlar

**Bankaya yatan para neden satışa eklenmiyor?** Satış, yapıldığı gün zaten yazıldı. Yeniden eklenirse iki kez sayılır.

**Kaydı neden değiştiremiyorum?** Sebebi kaydın penceresinde yazar. Gün kapalıysa önce günü açın. Satış "Yattı" ise önce banka ödemesini geri alın. Bunlar değilse yetkiniz yetmiyordur.

**"Satış ekle" düğmesi neden yok?** O günün kasaları kapanmış, kasa henüz açılmamış ya da yetkiniz yetmiyor olabilir. Geçmiş güne yalnızca "Yönetir" yetkisi olan kişi kayıt ekler.

**Banka kesintisini neden göremiyorum?** Kesinti mağazalara bölünmez. "Tüm mağazalar"ı seçin. Yine yoksa ödemenin içinde görmediğiniz bir mağazanın satışı vardır.

**İptal ettiğim kayıt nerede?** Tüm hareketler ekranında "İptal edilenleri göster"i işaretleyin. Toplamlara girmez.

**Mağazayı, kasayı, bankayı ya da gider türünü silebilir miyim?** Hayır. Yönetici "Düzenle"ye, sonra "Pasife al"a basar. Yeni kayıtlarda kullanılmaz, eski kayıtlar görünmeye devam eder. İçinde para olan kasa pasife alınamaz.

**Bankadaki toplam paramı görebilir miyim?** Hayır. Günlük yalnızca kartla satışlardan bankada bekleyen parayı gösterir.
