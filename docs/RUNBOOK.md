# Production Runbook

Bu doküman lansman sonrası operasyon ekibi için hızlı başvuru kaynağıdır.
Olağan dışı durumlar, deploy, backup/restore ve secret yönetimi konularını
kapsar. Hedef platform: **Railway / PaaS**.

---

## Hızlı Başvuru — En Sık Kullanılanlar

| İhtiyaç | Komut / Lokasyon |
|---------|------------------|
| Health check | `https://api.<domain>/actuator/health` |
| Logs tail | `railway logs --service backend --tail` |
| DB shell | `railway run --service backend psql $DATABASE_URL` |
| Restart | Railway dashboard → Service → "Restart" |
| Deploy | `git push origin main` (CI otomatik) |
| Rollback | Railway → Deployments → "Redeploy" eski commit. V120 ve sonrasında **önce bölüm 3b** |

---

## 1. Ortam Değişkenleri

Tüm secret'lar Railway environment variables üzerinde tutulur. **Hiçbiri**
`application*.properties` veya repo'da hardcoded olmamalıdır.

### Zorunlu (boş bırakılırsa servis fail-fast)
- `DATABASE_URL` — Postgres connection (Railway managed plugin)
- `JWT_SECRET` — 32+ karakter base64 (üretim: `openssl rand -base64 48`)
- `CORS_ALLOWED_ORIGINS` — Virgülle ayrılmış allowed origin'ler (örn. `https://siteniz.com,https://wms.siteniz.com`)

### Zorunlu (ödeme/fatura/kargo aktif olduğunda)
- `IYZICO_API_KEY`, `IYZICO_SECRET_KEY`, `IYZICO_BASE_URL`
- `LOGO_EFATURA_USERNAME`, `LOGO_EFATURA_PASSWORD`, `LOGO_EFATURA_ENDPOINT`
- Kargonomi credentials → admin panelden site_settings'e girilir

### Spring profile
- `SPRING_PROFILES_ACTIVE=prod` — production guard'ları aktive eder
  (MockInvoiceProvider devre dışı, fail-fast JWT, security headers, hostValidation).

### Host validation (opsiyonel ama önerilen)
- `APP_HOSTS_ADMIN=wms.siteniz.com,admin.siteniz.com`
- `APP_HOSTS_STORE=siteniz.com,www.siteniz.com`

---

## 2. Database Backup & Restore

### Otomatik snapshot (Railway Postgres)
Railway managed Postgres günlük otomatik snapshot alır. Dashboard → Data →
Backups sekmesinden manuel da tetiklenebilir. Restore prosedürü:

1. Dashboard → Data → "Restore" → Snapshot seç
2. Yeni DB instance'a restore et (eskisi korunur)
3. `DATABASE_URL` env var'ını yeni instance'a yönlendir
4. Service restart

### Manuel haftalık dış backup
```bash
# Cron veya GitHub Actions ile haftada bir:
railway run pg_dump $DATABASE_URL > backup-$(date +%Y%m%d).sql.gz
# S3 / Backblaze B2 / external storage'a yükle
```

### Felaket kurtarma
- RPO (Recovery Point Objective): 24 saat (Railway daily snapshot)
- RTO (Recovery Time Objective): 1-2 saat (restore + DNS cutover)

---

## 3. Deploy & Rollback

### Normal deploy
1. `main` branch'e merge — `.github/workflows/railway-deploy.yml` tetiklenir
2. CI test/lint/build çalışır
3. Railway otomatik deploy

### Acil rollback
1. Railway dashboard → Deployments
2. Sorunsuz son deploy'u bul → "..." → "Redeploy"
3. ~30s içinde önceki version aktif
4. **NOT:** Flyway migration'lar geri alınmaz; schema-breaking değişiklik
   yapan deploy rollback edilirse manuel `flyway repair` veya hotfix gerekir.
5. V120 ve sonrasından geri dönülüyorsa önce **bölüm 3b, Geri dönüş** okunur: eksi stok varken eski
   sürüm çalışmaz.

### Migration kontrol
Deploy öncesi yeni Vxx migration için:
```bash
mvn flyway:validate -Dflyway.url=$DATABASE_URL
```

---

## 3b. Depo çıkışı, sipariş payı ve eksi stok sürümü (V120-V123)

### Yayından önce
1. **Migration numaraları yeniden kontrol edilir.** `out-of-order` kapalıdır; önce yayına çıkan dal küçük
   numarayı alır. V119 `main` dalındadır (`feature/gunluk`). Birleştirmeden hemen önce:
   `git fetch && git ls-tree --name-only origin/main src/main/resources/db/migration/ | sort -V | tail -5`.
   Listede V120 ya da üstü varsa bu daldaki dosyalar yeniden numaralanır. Yayına çıkmış dosya değiştirilmez.
2. **Birlikte çıkacaklar ayrılmaz.** Aşama 1'in görevleri (sipariş payları) tek yayında çıkar. Aşama 2'de
   makbuzu siparişe bağlama, sipariş durumunun ilerlemesi ve formdaki öneriler (Görev 5-7) tek yayında
   çıkar. Yalnız biri yayındayken stok ikinci kez düşebilir.
3. Listeler alınır (hiçbir şey yazmaz): `psql "$DATABASE_URL" -f docs/release-checks-before.sql`

| Liste | Ne yapılır |
|---|---|
| 1. Süresi dolmuş havale siparişleri | Bu iş bugüne kadar hiç çalışmıyordu. Yayından sonraki **ilk çalışmada listenin tamamı iptal edilir.** Ödemesi gelmiş olan önce onaylanır |
| 2. Bağlanmadan çıkmış mal, açık sipariş | Sipariş teslim edilince stok ikinci kez düşer. Müşteri listeyi elle kontrol eder; otomatik düzeltme yoktur |
| 3. Stok satırı yazılmamış emanet kalemleri | Yeni sürümde tamamlanınca da iptal edilince de stok oynatmaz. Yayından önce tamamlanır ya da iptal edilip yeniden girilir |
| 4. Bir kısmı çıkmış, ikinci sevkiyatı açık siparişler | Çıkan ve yoldaki adet siparişle karşılaştırılır |
| 5. Son migration'lar | V119 görünmüyorsa 1. adıma dönülür |

4. Eski ve yeni sürüm birlikte ayaktayken **siparişe bağlı ileri tarihli çıkış girilmez**; eski sürüm
   siparişin payını yazmaz.

### Yayından sonra
Aşamalar sırayla çıkar, her birinden sonra bir gün gerçek kullanım izlenir. Sonra:
`psql "$DATABASE_URL" -f docs/release-checks-after.sql`

- **1. liste, rezervesi tutmayan satırlar.** Önceki sürümde stok ayarları ekranında herhangi bir şeyi
  kaydetmek, yalnızca not yazmak bile, satırın rezervesini **0'a çekiyordu**. Bozulmuş satırlar kendiliğinden
  düzelmez. `fark` eksiyse rezerve söz verilen maldan azdır, o mal başkasına satılabilir. Artıysa sahibi
  bulunamamıştır; ekranda "Kaynağı bulunamadı" yazar. Düzeltmesi aşağıdadır.
- **2. liste, `REFUND_PENDING` ödemeler.** Ödenmiş siparişe gelen ikinci başarılı ödeme böyle saklanır.
  Para **ödeme kuruluşunun panelinden elle** iade edilir; uygulama kendisi iade etmez.

**Rezervesi tutmayan satırı düzeltme.** Var olan bir satırın rezervesini değiştiren **ekran yoktur**; stok
ayarları rezerveyi yalnızca gösterir. `PUT /api/admin/stocks/{id}` de rezerveyi yükseltirken mal yetmiyorsa
`INSUFFICIENT_STOCK` ile reddeder. Düzeltme veritabanında, satır satır yapılır:

1. Yedek alınır ve liste **yeniden** çalıştırılır; eski çıktıyla düzeltme yapılmaz.
2. Raftaki mal sayılır, "Rezerveyi kim tutuyor?" dökümündeki siparişlere bakılır. `fark` artıysa rezerveyi
   birinin bilerek (Excel'den ya da stok girişinde) yazmadığından emin olunur. Adet de yanlışsa önce o,
   "Stok ekle" ya da "Stok çıkar" ile düzeltilir ve liste bir kez daha alınır.
3. Listedeki üç sayı yerine yazılır:
   `UPDATE stocks SET reserved_quantity = <bilinen_sahipler>, version = version + 1 WHERE id = <stok_satiri> AND reserved_quantity = <rezerve>;`
4. `UPDATE 1` beklenir. `UPDATE 0` ise satır bu arada değişmiştir; 1. adıma dönülür.
5. Liste yeniden çalıştırılır, satır görünmemelidir. Bu düzeltme denetim kaydına yazılmaz; satır, eski ve
   yeni sayı ayrıca not edilir.

Rezerve raftaki adedi aşarsa kullanılabilir eksiye iner. Bu doğrudur: mal gerçekten eksiktir, satır
tedarik listesine düşer ve yeniden satılmaz.

Excel yüklemesi de rezerveyi yazar ama bu iş için önerilmez: satırın adedini, minimum seviyesini ve emanete
ayrılanını da dosyadakiyle değiştirir (boş hücre 0 olur), arada yapılan satışı ezer. Adedi değiştirirse elle
stok düzeltmesi sayılır ve sonradan girilen fişte sorulur.

### Kullanımda bilinmesi gerekenler
- Panelden teslim edilmiş siparişin yerine **değişim malı** gönderiliyorsa makbuz **siparişe bağlanmaz**.
  Bağlanırsa mal, siparişin tesliminde düşmüş sayılır ve stoktan düşmez.
- Elle fişte teslim edilmiş siparişi seçmek bunun için değildir: o mal zaten çıkmıştır.

### Geri dönüş
Önce eksi satırlar kapatılır (`release-checks-after.sql`, 3. liste). Eski sürüm eksideki satırı
kaydedemez; mal girişi bile sonucu eksi bırakıyorsa reddedilir. `quantity >= 0` kısıtı da eksi satır
varken geri konamaz.

Önceki sürüme dönüldüyse yeni sürüm yeniden açılmadan önce [`rollback-repair.sql`](rollback-repair.sql)
çalıştırılır. Eski sürüm bağlı sevkiyatın sipariş payını ve kapattığı siparişin payını yazmaz.
Onarılmazsa yeni sürüm hata vermeden başka siparişin rezervesini siler. V120 bunu yalnız ilk yayında
düzeltir.

**Geri dönerken**
1. Eksi stok satırlarını sıfırla.
2. Eski sürümün açıldığı saati (Türkiye saati) not et. Betik bu saati ister, çünkü yeni sürümün bilerek
   yazdığı 0 ile eski sürümün yazmadığı değer yalnız zamanla ayırt edilir.

**Yeniden yayınlarken**
1. Uygulamayı durdur ve yedek al.
2. Denemeyi çalıştır; hiçbir şey yazılmaz:
   `psql "$DATABASE_URL" -v baslangic="2027-01-05 14:30" -f docs/rollback-repair.sql`
3. Listeleri oku. 1 ve 2 değişecek kayıtlardır. 3'te yalnız malı geri gelip yeniden gönderilecek
   siparişler kalmalıdır.
4. Aynı komuta `-v uygula=evet` ekleyip çalıştır. İkinci kez çalıştırmak bir şey değiştirmez.
5. Yeni sürümü yayınla. Betik daha sonra yeniden çalıştırılacaksa eski sürümün kapandığı saat de verilir:
   `-v bitis="2027-01-05 18:00"`.

**4. liste: rezervesi sahipleriyle tutmayan satırlar.** Betik stoğa dokunmaz. Eski sürüm teslim ve iptalde
kalemin tek satırını çözer; setin üyeleri, ikinci depo ve "İade Edildi" yapılan sipariş rezervede kalabilir.
Fark geri dönüşten önce de olabilir (örneğin Excel'den yazılmış rezerve). Raftaki adet sayılır, farkın
nedeni bulunursa yalnız o satır, yukarıdaki "Rezervesi tutmayan satırı düzeltme" adımlarıyla düzeltilir.

**Betiğin düzeltmediği üç durum**
- Eski sürümün tamamladığı bağlı makbuz: pay yazılmaz (V120 de yazmaz). Bu mal sonradan sevkiyat iadesiyle
  dönerse, aynı siparişin iade talebinde "Teslim Alındı" malı ikinci kez ekler; stok elle düzeltilir.
- Geri dönüşten önce planlanmış bağlı çıkışın adedi eski sürümde artırıldıysa payı eski kalır. Yeni sürüm
  açılınca plan iptal edilip yeniden girilir.
- Siparişi iadeyle kapanmış, malı hâlâ yolda olan sevkiyat (`released_by_order > 0`, V123): betik bu kaleme
  dokunmaz. Eski sürüm sevkiyatı tamamlarsa stok doğru düşer; iptal eder ya da silerse mal rezervede sahipsiz
  kalır ve 4. listede görünür.

---

## 4. Olağan Dışı Durumlar

### Uygulama başlamıyor — JWT_SECRET hatası
```
FATAL: Production'da JWT_SECRET zayıf/eksik
```
**Çözüm:** `openssl rand -base64 48` ile yeni secret üret, Railway env'e ekle,
restart. **Mevcut tokenları geçersiz kılar** — tüm kullanıcılar yeniden login.

### Uygulama başlamıyor — Flyway migration error
1. Loglarda hata mesajını oku (`Migration V58 failed: ...`)
2. Migration script'i düzelt → yeni commit
3. Eğer migration kısmen çalıştıysa: `mvn flyway:repair` ile metadata table'ı düzelt
4. Production'da elle SQL düzeltme **kaçınılmaz** ise: `mvn flyway:repair`'den önce
   manuel düzeltmeyi yap, sonra repair.

### Iyzico ödeme akışı çalışmıyor
1. `/api/admin/payment-transactions` → status filter
2. Iyzico admin paneli → Conversations
3. Loglarda `IyzicoPaymentGateway` exception'ı ara
4. Test mode yanlış olabilir: `application-prod.properties` `IYZICO_BASE_URL`
   `https://api.iyzipay.com` (live) olmalı, `https://sandbox-api.iyzipay.com` değil

### E-fatura kesilmiyor
1. `/api/admin/invoices` → ERROR status filter
2. `InvoiceStatusPollingJob` çalışıyor mu? Log'da arar
3. Logo eLogo SOAP credentials doğru mu?
4. **Uyarı:** Loglarda `MockInvoiceProvider AKTİF — PRODUCTION ORTAMI!` görüyorsan
   `invoice.mock-enabled=false` ayarlanmamış demektir, hemen düzelt.

### Disk dolu (görsel uploads)
- `/var/lib/uploads/` (Railway volume) bulup eski/orphan görselleri temizle
- Plan: Cloudflare R2 / S3'e taşıma — bkz. Faz 3 NICE-TO-HAVE

### Rate-limit / brute-force saldırısı
- Loglarda `RateLimitFilter` ve `AdminLoginAttemptTracker` mesajları
- IP whitelist gerekirse Railway → Networking → IP Allow List
- Aşırı kötü durumda Cloudflare ekleyip rate-limit edge'e taşı

---

## 5. Domain ve SSL

### DNS kayıtları
| Subdomain | Tip | Hedef |
|-----------|-----|-------|
| `siteniz.com` (root) | A / ALIAS | Railway frontend |
| `www.siteniz.com` | CNAME | `siteniz.com` |
| `wms.siteniz.com` | CNAME | Railway frontend (admin host) |
| `api.siteniz.com` | CNAME | Railway backend |

### SSL
- Railway managed TLS — otomatik Let's Encrypt renewal (60 günde bir)
- Force HTTPS: nginx/Railway proxy katmanında HTTP→HTTPS redirect zorunlu
- HSTS header backend'den geliyor (1 yıl, includeSubDomains, preload)

### Cookie domain ayrımı
- Store cookies: `Domain=.siteniz.com` (subdomain'ler arası paylaşılır mı? Hayır,
  admin token'ı store'a sızmasın). 
- Admin cookies: `Domain=wms.siteniz.com` veya `Domain=admin.siteniz.com`
- **NOT:** JWT şu an Authorization header'ında. Cookie'ye geçilirse bu kuralı uygula.

---

## 6. Monitoring & Alerts

### Sağlık probları (uptime monitoring)
- `https://api.siteniz.com/actuator/health` → 200 + `{"status":"UP"}`
- `https://siteniz.com/` → 200
- UptimeRobot / BetterStack ile 1dk aralıkla kontrol

### Critical alerts (set up)
- Health probe down 2 dakika → operator notification
- Disk > 85% → email
- Iyzico callback 5xx → ALERT
- Logo eFatura submission ERROR son 24h → admin digest e-mail (zaten var)

### Loglar
- Railway → Logs (real-time tail)
- Hata yoğunluğu artarsa: Sentry/GlitchTip entegrasyonu (Faz 1)

---

## 7. KVKK / GDPR Müşteri Talebi Akışları

### Veri ihracı talebi
1. Müşteri `/hesabim/gizlilik` → "Verilerimi İndir" otomatik
2. Manuel destek talebi geldiyse: `GET /api/admin/customers/{id}/data-export` (TODO)

### Hesap silme talebi
1. Müşteri `/hesabim/gizlilik` → "Hesabımı Sil" otomatik (UI çift onaylı)
2. Yasal saklama gereği sipariş geçmişi korunur, PII anonimleştirilir
3. Aktif siparişi olan müşteri için 409 döner — operator destek vermeli

### Talep raporu
```sql
-- Son 30 günde veri ihracı talep edenler
SELECT id, email, data_export_requested_at FROM customers
WHERE data_export_requested_at >= NOW() - INTERVAL '30 days';

-- Anonimleştirilen hesaplar (denetim için)
SELECT id, status_note, anonymized_at FROM customers
WHERE anonymized_at IS NOT NULL ORDER BY anonymized_at DESC;
```

---

## 8. İletişim & Sorumluluk

| Konu | Kim |
|------|-----|
| Prod incidents | Tech lead (telefon) |
| Yasal/KVKK | DPO / hukuk müşaviri |
| Ödeme operasyon | Finance + Iyzico hesap yöneticisi |
| Kargo operasyon | Operasyon + Kargonomi destek |

---

## 9. Lansman Öncesi Final Kontrol Listesi

Checkout/payment/invoice tüm yollar smoke test:
- [ ] Misafir checkout → ödeme → fatura → e-posta
- [ ] Üye checkout → ödeme → fatura → e-posta
- [ ] Sözleşme modal açılıyor, scroll-to-bottom çalışıyor
- [ ] KVKK veri ihracı çalışıyor, JSON indiriliyor
- [ ] KVKK hesap silme çalışıyor (test kullanıcısıyla)
- [ ] Cookie banner kategori bazlı, GA reject edilince yüklenmiyor
- [ ] /sitemap.xml çıktısı doğru, ürünler+kategoriler+CMS sayfaları var
- [ ] /robots.txt erişilebilir
- [ ] Footer'da ETBİS QR + KEP + vergi kimliği görünüyor
- [ ] Security headers: `curl -I https://siteniz.com` → HSTS, X-Frame-Options
- [ ] securityheaders.com → A+
- [ ] SSL Labs → A+
- [ ] PageSpeed Insights mobile → 70+
- [ ] Iyzico sandbox 3DS akışı → tek charge
- [ ] Logo eFatura sandbox → XML gönderildi → APPROVED
- [ ] Kargonomi sandbox → label download
- [ ] DB backup restore → staging'de doğrulandı
