# Günlük kullanım kılavuzu

Günlük, mağazalarınızın satışlarını, tahsilatlarını, giderlerini, kasadaki parayı ve banka hesaplarını yazdığınız defterdir. Üst menüdeki **Günlük** düğmesiyle açılır. İçinde şu ekranlar vardır: **Bugün**, **Tahsilat**, **Bankalar**, **Giderler**, **Tüm hareketler**, **İşlem kayıtları**, **Mağazalar ve yetkiler**. Son iki ekranı yalnızca yönetici ve bir mağazada "Yönetir" yetkisi olan kişiler görür.

## 1. İlk kurulum

Kurulumu yönetici, **Mağazalar ve yetkiler** ekranında bu sırayla yapar.

1. **Mağaza:** "Mağaza ekle"ye basın, adını yazın, kaydedin.
2. **Kasa:** Mağazanın kartında "Kasa ekle"ye basın.
   - **Açılış nakdi:** Açılış günü kasada bulunan para. Kasa boşsa boş bırakın.
   - **Açılış tarihi:** Bu tarihten önceye nakit kayıt ve taksitli satış girilemez.
   - Yönetici bu ikisini, o kasada ilk kez gün kapatılana kadar düzeltebilir.
   - **Taşı:** Yönetici kasayı başka mağazaya taşır ve eski kayıtların nerede görüneceğini seçer. "Eski mağazada kalsın" derseniz yeni mağazada kasa açılır, içindeki para bugünün tarihiyle aktarılır, eski kasa pasife alınır. Eski kasadaki bir nakit satışı sonradan azaltacak ya da silecekseniz önce o günkü "Kasalar arası aktarım" kaydının tutarını düşürün. "Yeni mağazaya geçsin" derseniz nakit kayıtlar, taksitli satışlar ve gün kapanışları da geçer, iki mağazanın geçmiş toplamları değişir. Kart ve havale kayıtları iki durumda da eski mağazada kalır.
3. **Banka:** "Bankalar" listesine bakın. Ziraat Bankası ve İş Bankası hazır gelir. Başka bankanız varsa "Banka ekle"ye basın. "Düzenle" ile şunları da yazabilirsiniz:
   - **IBAN:** Havaleyle satışta ekrana gelir, kopyalayıp müşteriye gönderirsiniz.
   - **Kart kesinti oranı:** Kartla satışta kesinti kendiliğinden hesaplanır.
   - **Başlangıç bakiyesi ve tarihi:** Hesaptaki parayı yazarsanız ekranda "Kayıtlara göre bakiye" görünür. Bakiyeyi yalnızca yönetici görür.
4. **Devreden alacak:** Günlük'ten önce kartla sattığınız ama parası henüz yatmamış satışlar varsa, bankanın yanındaki "Devreden alacak ekle"ye basın. Tutarı ve satışların yapıldığı günü yazın. Bu tutar satış toplamına eklenmez, yalnızca bankada bekleyen para olarak görünür.
5. **Devreden taksit:** Günlük'ten önce taksitle sattığınız ve hâlâ alacağınız olan müşteriler varsa **Tahsilat** ekranında "Devreden taksit ekle"ye basın. Müşteriyi, kalan tutarı ve vadeleri yazın. Satış toplamına eklenmez.
6. **Yetki:** "Kim neyi yapabilir" tablosunda her kişiye, her mağaza için ayrı yetki seçin. Seçiminiz hemen kaydedilir.

Kişi tabloda yoksa önce kullanıcı ekleyin: üst menüde **Ayarlar**, **Yönetici Ayarları**, **Kullanıcılar**, "Yeni Kullanıcı". Yalnızca Günlük'ü kullanacak kişiye "Günlük Kullanıcısı" yetkisini seçin. Sonra tabloya dönüp mağaza yetkisini verin; vermezseniz kişi hiçbir mağazayı göremez.

| Yetki | Neler yapabilir |
|---|---|
| Erişim yok | Mağazayı hiçbir listede ve toplamda görmez. |
| Görür | Kayıtlara ve toplamlara bakar, kayıt giremez. |
| Kayıt girer | Bugüne satış, tahsilat, gider, havale, ödeme ve kasa hareketi ekler. Kendi girdiği kaydı yalnızca aynı gün, kasa kapanmadan düzeltir ya da siler. |
| Yönetir | Geçmiş günlere de girer, herkesin kaydını düzeltir ve siler, işlem kayıtlarını görür, kayıtları "kontrol edildi" diye işaretler, taksit vadelerini değiştirir, günü kapatır ve açar, bankadan yatan parayı işler, kasa ekler. |

Yönetici her mağazada yetkilidir, bu yüzden tabloda yer almaz. Mağaza, banka, gider türü ve yetkileri yalnızca yönetici düzenler.

## 2. Her gün

**Bugün** ekranını açın. Birden çok mağaza görüyorsanız üstten mağaza seçebilir ya da "Tüm mağazalar"da kalabilirsiniz.

**Satış girmek için** "Satış ekle"ye basın. Tutarı yazın, nasıl ödendiğini seçin, kaydedin. Kasa yalnızca nakitte ve taksitli satışta sorulur; kart ve havalede, birden çok mağazanız varsa yalnızca mağaza sorulur.
- **Nakit:** Kasadaki paraya eklenir.
- **Kredi kartı:** Bankayı seçin. Kesilen komisyonu, komisyon oranını ya da hesaba geçecek tutarı yazın; birini yazınca öteki ikisi hesaplanır. Banka ödeyene kadar "Bankada bekliyor" yazar. Kesinti, para yatınca kendiliğinden gidere geçer; ayrıca gider yazmayın.
- **Havale:** Bankayı seçin. Para hesaba geçmiş sayılır.
- **Taksitli:** 3. bölüme bakın.
- **Müşteri adı soyadı ve telefon** isteğe bağlıdır, yalnızca taksitlide ad zorunludur. Daha önce yazdığınız müşteriler siz yazarken önerilir. Yöneticiye sistemde kayıtlı müşteriler de önerilir; seçince telefonu da dolar.
- Müşteri yarısını nakit, yarısını kartla ödediyse iki ayrı satış girin.

**Gider girmek için** "Gider ekle"ye basın. Tutarı yazın, ne için olduğunu (kira, yemek, fatura gibi) ve nereden ödendiğini seçin. "Kasadan nakit" seçerseniz kasadaki para azalır. Havaleyle ödediyseniz "Havale"yi; senet, fatura ya da otomatik ödeme gibi hesaptan çıkan başka bir ödemeyse "Bankadan ödenen"i seçip bankayı işaretleyin. İkisi de seçtiğiniz bankadaki hesaptan düşer. Kartla ya da banka hesabından ödenen giderin kasayla ilgisi yoktur; kasa sorulmaz.

**Kasadaki parayla ilgili diğer işler** "Kasalar" bölümünde, her kasanın yanındadır. Hiçbiri satış ya da gider sayılmaz.
- **Para koy:** Örneğin para üstü için kasaya para koyduğunuzda. Açıklama zorunludur.
- **Para al:** Kasadan para aldığınızda. Açıklama zorunludur.
- **Aktar:** Bir kasadan diğerine para geçirdiğinizde. Kayıt girebileceğiniz en az iki açık kasa varsa görünür.
- **Bankaya yatır:** Kasadaki nakdi bankaya elden yatırdığınızda.

Kasada olandan fazlasını harcayamaz, alamaz ya da yatıramazsınız.

**Düzeltmek ya da silmek için** kaydın üstüne basın. Değişikliği yazıp kaydedin ya da "Kaydı sil"e basıp sebebini yazın. Silinen kayıt toplamlardan çıkar ama izi kalır: kimin, ne zaman, neyi değiştirdiği ya da sildiği "İşlem kayıtları"nda durur.

**Kontrol etmek için** doğruladığınız kaydın yanındaki kutuyu işaretleyin. Üstte kaç kaydın kontrol edildiği yazar, "Hepsini işaretle" kalanların tamamını işaretler. Kayıt sonradan düzeltilirse işareti kalkar. İşaretlemek için "Yönetir" yetkisi gerekir. Tüm hareketler ekranında "Yalnızca kontrol edilmemişler"i seçerek kalanları bulabilirsiniz.

**Renkler:** Satış mavi, giren para yeşil, çıkan para kırmızıdır.

**Başka bir güne bakmak için** tarihin yanındaki oklara basın. "Bugüne dön" sizi bugüne getirir.

## 3. Tahsilat ve taksitli satış

**Tahsilat**, müşteriden aldığınız ama yeni satış olmayan paradır: eski borcuna ya da taksidine ödediği para. Satış toplamına eklenmez.

1. Bugün ya da **Tahsilat** ekranında "Tahsilat ekle"ye basın.
2. Ne için olduğunu seçin. **Müşteri ödemesi:** taksit planı yoktur, müşterinin adını yazın. **Taksit ödemesi:** listeden müşterinin planını seçin, yoksa planda borcu görünmeye devam eder.
3. Tutarı yazın ve paranın nereye girdiğini seçin. **Kasa** ise hangi kasa, **Kredi kartı** ya da **Havale** ise hangi banka olduğunu seçin.
4. "Kaydet"e basın. Son tahsilatlar **Tahsilat** ekranında üstte durur; üstüne basıp düzeltebilir ya da silebilirsiniz.

### Taksitli satış

1. "Satış ekle"ye basın, tutarı yazın, **Taksitli**'yi seçin.
2. Peşinat aldıysanız yazın ve nasıl ödendiğini seçin.
3. Kaç taksit olduğunu ve ilk vadeyi seçin. Taksitler aydan aya kendiliğinden bölünür. Farklı tutar ya da gün için "Planı gör ve düzenle"ye basın.
4. Müşterinin adını yazıp kaydedin. Telefonunu da yazarsanız sonra WhatsApp'tan hatırlatabilirsiniz.

Satışın tamamı satıldığı gün satışa yazılır. Taksitler geldikçe satışa yeniden eklenmez, "Tahsilat" olarak ayrı görünür.

**Taksit tahsil etmek için** **Tahsilat** ekranında müşterinin yanındaki "Tahsil et"e basın ya da "Tahsilat ekle"de "Taksit ödemesi"ni seçin. Taksidin bir kısmını ya da kalanın tamamını da alabilirsiniz; para en eski taksitten düşülür.

**Tahsilat** ekranının "Taksit planları" bölümünde toplam alacağı, gecikenleri ve yaklaşanları görürsünüz. Müşterinin adına basınca planı açılır:
- **Vadeleri değiştir:** Ödenmemiş taksitlerin gününü ve tutarını değiştirir. Toplam aynı kalır. "Yönetir" yetkisi gerekir.
- **WhatsApp'tan hatırlat:** Mesaj hazır açılır, siz gönderirsiniz. Telefon yazılıysa görünür.

Taksitli satışın tutarı sonradan değişmez. Yanlışsa satışı silip yeniden yazın; tahsilat girdiyseniz önce onu silin.

## 4. Banka hesapları

**Bankalar** ekranında her banka için bekleyen kart parasını, bu ay hesaba gireni, IBAN'ı ve yöneticiyseniz bakiyeyi görürsünüz.
- **Havale geldi:** Hesaba gelen para. Satış mı, tahsilat mı, başka bir şey mi olduğunu seçin. "Diğer" satış sayılmaz.
- **Ödeme yap:** Hesaptan çıkan para. Gider mi, başka bir ödeme mi olduğunu seçin. "Diğer" gider sayılmaz, örneğin kredi kartı borcu.
- **Virman:** Bir bankadan ötekine para geçirmek. Satış ya da gider sayılmaz. Yalnızca yönetici girer ve görür.
- **Hesap hareketleri:** Seçtiğiniz tarihlerde hesaba giren ve çıkan her şey. Banka kartındaki "Bu ay hesaba giren" satırına basınca da açılır. Havale ile girdiğiniz tahsilat burada, kartla girdiğiniz ise banka yatırana kadar "Bekleyen kart parası"nda durur.

"Kayıtlara göre bakiye" yalnızca Günlük'e yazdıklarınızdan hesaplanır, bankaya bağlanmaz. Bankanızdaki tutarla farklıysa yazılmamış bir hareket vardır.

## 5. Banka kart paranızı yatırınca

1. **Bankalar** ekranını açın ve bankayı seçin.
2. Yatan paranın içindeki kayıtları işaretleyin.
3. "Yatan parayı işle"ye basın.
4. **Hesaba geçen tutar** alanına banka hareketinizde görünen tutarı, **Yattığı gün** alanına günü yazın.
5. Banka bir müşterinin iadesini bu paradan kestiyse **Düşülen iade** alanına yazın. Bu tutar burada gidere yazılmaz; henüz girmediyseniz "Müşteri iadesi" gideri olarak ayrıca ekleyin.
6. Banka kesintisini ekranda kontrol edip kaydedin.

Örnek: 10.000 TL satış seçtiniz, hesaba 9.800 TL geçti. Satışlar "Yattı" olur, 200 TL banka kesintisi gidere yazılır. Satış toplamınız değişmez.

**Yanlış işlediyseniz** aynı ekranda aşağıdaki "yatan toplu ödemeler" listesinden ödemenin gününe basın, "Ödemeyi geri al"a basıp sebebini yazın. Satışlar yeniden bekler, kesinti giderden çıkar. Liste son 30 günü gösterir; daha eskisi için tarihleri değiştirin.

Bu işlemler için ödemenin içindeki bütün satışların mağazalarında "Yönetir" yetkisi gerekir. İçinde devreden alacak varsa yalnızca yönetici yapabilir.

## 6. Gün sonu

1. **Bugün** ekranında, "Kasalar" bölümünde kasanın yanındaki "Say ve kapat"a basın.
2. Kasadaki parayı sayıp yazın. Ekran hemen "Kasa tam" der ya da ne kadar eksik veya fazla olduğunu gösterir.
3. "Kasayı kapat"a basın.

Fark varsa "Kasa farkı" olarak ayrıca yazılır, satışa ya da gidere eklenmez. Ertesi gün saydığınız tutardan başlar.

Kapanan güne ve öncesine o kasadan yeni nakit kayıt ve taksitli satış girilmez; kart, havale ve bankadan ödenen girilir. Kapalı gündeki eski bir kaydı mağazayı yöneten kişi günü açmadan düzeltebilir ya da silebilir: saydığınız para değişmez, olması gereken tutar ve kasa farkı yeniden hesaplanır.

Yeni nakit kayıt ya da taksitli satış eklemek ya da yeniden saymak için "Günü aç"a basıp sebebini yazın. Yalnızca en son kapanan gün açılabilir. Açınca kasa farkı da kalkar; sonra yeniden sayıp kapatın.

Günü kapatmak ve açmak için "Yönetir" yetkisi gerekir. Her gün kapatmak zorunlu değildir.

## 7. Giderler ve Tüm hareketler

**Giderler** ekranı bu ay neye ne kadar harcadığınızı ve gider kayıtlarını gösterir. Başka bir dönem için "Geçen ay" ya da "Bu yıl"a basın, isterseniz başlangıç ve bitiş tarihini kendiniz yazın. "Bu ay" sizi geri getirir. Buradan da "Gider ekle" ile gider girebilirsiniz.

**Tüm hareketler** ekranında bütün kayıtları ararsınız. Müşteri adı, telefon, açıklama, gider türü ya da kişi adı yazabilir; tür, tarih, mağaza, kasa, ödeme şekli, banka, gider türü ve giren kişiye göre süzebilirsiniz. Telefonda bunların bir kısmı "Diğer filtreler" düğmesinin altındadır. Üstteki toplamlar yalnızca görünen sayfanın değil, bulunan bütün kayıtlarındır. "Temizle" bütün filtreleri kaldırır.

**İşlem kayıtları** ekranında kimin, ne zaman, neyi eklediği, düzelttiği ya da sildiği yazar; düzeltmede eski ve yeni değer, silmede sebep görünür. Gün kapatma ve açma da buradadır. Kişiye, işleme, kayıt türüne, mağazaya ve tarihe göre süzebilir, müşteri ya da açıklama arayabilirsiniz. Tarih, kaydın günü değil işlemin yapıldığı gündür. Bu kayıtlar değiştirilemez ve silinemez.

## 8. Sık sorulanlar

**Bankaya yatan para neden satışa eklenmiyor?** Satış, yapıldığı gün zaten yazıldı. Yeniden eklenirse iki kez sayılır.

**Kaydı neden değiştiremiyorum?** Sebebi kaydın penceresinde yazar. Gün kapalıysa önce günü açın. Satış "Yattı" ise önce banka ödemesini geri alın. Bunlar değilse yetkiniz yetmiyordur.

**"Satış ekle" düğmesi neden yok?** Yetkiniz yetmiyor ya da mağaza pasif olabilir. Kasalar kapandıysa kart ve havale yine girilir. Geçmiş güne yalnızca "Yönetir" yetkisi olan kişi kayıt ekler.

**Banka kesintisini neden göremiyorum?** Kesinti mağazalara bölünmez. "Tüm mağazalar"ı seçin. Yine yoksa ödemenin içinde görmediğiniz bir mağazanın satışı vardır.

**İptal ettiğim kayıt nerede?** Tüm hareketler ekranında "İptal edilenleri göster"i işaretleyin. Toplamlara girmez.

**Mağazayı, kasayı, bankayı ya da gider türünü silebilir miyim?** Hayır. Yönetici "Düzenle"ye, sonra "Pasife al"a basar. Yeni kayıtlarda kullanılmaz, eski kayıtlar görünmeye devam eder. İçinde para olan kasa pasife alınamaz.

**Bankadaki toplam paramı görebilir miyim?** Yönetici görebilir. Önce bankanın "Düzenle" penceresinde başlangıç bakiyesini ve tarihini yazın.

**Taksitli satış neden kasadaki parayı artırmadı?** Kasaya yalnızca nakit aldığınız peşinat ve nakit taksitler girer.
