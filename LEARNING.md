# SplitApp — Geliştirme günlüğü ve öğrenme rehberi

> Her önemli aşamadan sonra güncellenir. Her bölümde: **ne geliştirildi · neden bu yöntem · değişen dosyalar ·
> teknolojiler · veri akışı · güvenlik önlemleri · hangi dosyaları incelemeliyim.**
> Aşama 0–3'ün kavram notları (Spring temelleri, JPA, Flyway, DTO, exception'lar) `LEARNING_NOTES.md`'de.
> Burada tekrar edilmez, atıf yapılır.

## Genel mimari (şu anki hali)

```
Android uygulaması (henüz yok)
        │  HTTPS + JSON, "Authorization: Bearer <access token>"
        ▼
Spring Security filtre zinciri ── token yoksa/geçersizse 401 {"error": ...}
        ▼
Controller (HTTP)  →  Service (iş kuralları, @Transactional)  →  Repository (JPA)  →  PostgreSQL
                            │
                            └─ GroupAccess: "bu kullanıcı bu grubun üyesi mi?" (tek kapı)
```

Paketler özelliğe göre ayrılmış: `auth` (giriş/oturum), `account` (doğrulama, şifre, silme), `user` (profil),
`group` (gruplar, davetler), `finance` (harcamalar, ödemeler, bakiyeler, faturalar), `task` (görevler, sıralı
ev işleri), `shopping` (alışveriş listesi), `security`, `mail`, `web` (e-posta
sayfaları), `common` (ortak parçalar).

---

## Aşama 4 — Kayıt (Register)

**Ne geliştirildi?** `POST /auth/register`: isim/e-posta/şifre doğrulama, e-posta benzersizliği, bcrypt.

**Neden bu yöntem?**
- **Bean Validation** (`@NotBlank`, `@Email`, `@Size`) kuralları DTO'nun üzerinde, okunabilir şekilde tutar.
  `@GroupSequence` alanları sabit sırayla (isim → e-posta → şifre) kontrol eder, böylece hep tek ve tahmin
  edilebilir bir hata mesajı döner.
- **Özel constraint `@MaxUtf8Bytes`:** bcrypt şifrenin yalnızca ilk 72 **baytını** kullanır. "ç" 2 bayttır,
  bu yüzden karakter sayısı yetmez.
- **Normalizasyon DTO'da:** `" Ceyda@Mail.COM "` önce `"ceyda@mail.com"` yapılır, sonra doğrulanır.
  Aksi halde boşluklu adres `@Email`'den geçemezdi.
- **İki katmanlı benzersizlik:** önce `existsByEmail` (normal durum), sonra veritabanındaki `UNIQUE`
  kısıtı (aynı anda gelen iki istek). `saveAndFlush` hatayı hemen ortaya çıkarır; sadece `users_email_key`
  ihlali 409'a çevrilir, diğer veritabanı hataları gizlenmez.

**Dosyalar:** `auth/RegisterRequest.kt`, `common/MaxUtf8Bytes.kt`, `auth/AuthService.kt`, `auth/AuthController.kt`,
testler: `RegisterRequestValidationTest` (unit), `AuthControllerTest` (HTTP), `AuthServiceIntegrationTest` (eşzamanlılık).

**Eşzamanlılık testi ne kanıtlıyor?** 8 thread aynı anda aynı e-postayla kayıt olur. Test, birden fazla
thread'in INSERT'e kadar geldiğini sayar (`saveAndFlush` çağrı sayısı ≥ 2). Yani yarış gerçekten yaşanmış
ve onu veritabanı kısıtı durdurmuştur. Sadece "1 kullanıcı oluştu" demek bunu kanıtlamazdı.

---

## Aşama 5 — Giriş, JWT ve oturum yönetimi

**Ne geliştirildi?** `login`, `refresh`, `logout`, `GET /me`. Spring Security ile varsayılanı "kapalı" olan API.

**Teknolojiler:**
- **Spring Security:** Her istek controller'a gelmeden önce bir **filtre zincirinden** geçer.
  `SecurityConfig` hangi yolların herkese açık olduğunu söyler, geri kalan her şey giriş ister
  (*deny by default*: yeni bir endpoint unutulsa bile korumalı kalır).
- **JWT (JSON Web Token):** `header.payload.imza`. İçinde kullanıcı id'si (`sub`) ve bitiş zamanı (`exp`) var.
  Sunucu gizli anahtarla imzalar. Böylece her istekte veritabanına bakmadan "bu token'ı ben verdim ve
  süresi dolmamış" diyebilir. **OAuth2 Resource Server** modülü bu kontrolü bizim yerimize yapar.

**Neden iki token?**

| | Access token | Refresh token |
|---|---|---|
| Ömür | 15 dakika | 30 gün |
| Nerede kontrol edilir | İmza ile, veritabanına gitmeden | Veritabanında (hash'i) |
| Çalınırsa | En fazla 15 dk işe yarar | Bir kez kullanılınca geçersiz olur (rotation) |

- **Rotation ve yeniden kullanım tespiti:** her `refresh` eski token'ı iptal edip yenisini verir. İptal
  edilmiş bir token tekrar gelirse biri kopyalamış demektir ve o cihaz oturumunun tamamı (`family_id`) iptal edilir.
- **`noRollbackFor`:** iptal işlemi yapılıp sonra exception fırlatılıyor. Normalde exception transaction'ı geri
  alır ve iptal kaybolurdu. Bu ayar onu önler. Aynı sebeple `AuthService.refresh` bilerek `@Transactional` değil.
- **`@Modifying(clearAutomatically = true)`:** toplu `UPDATE` sorgusu Hibernate'in bellekteki kopyalarını
  atlar. Temizlemezsek aynı transaction'da eski (iptal edilmemiş) kopyayı görürüz. Bunu bir test yakaladı.

**Veri akışı (giriş):**
```
POST /auth/login {email, password}
 → LoginAttemptLimiter: son 15 dk'da 5 hata varsa 429
 → findByEmail → bcrypt.matches (kullanıcı yoksa sahte hash'le karşılaştır: süre aynı kalsın)
 → SessionService.startSession → refresh token (rastgele 256 bit) üret, SHA-256'sını kaydet
 → TokenIssuer → access token (JWT) imzala
 ← {accessToken, refreshToken, expiresIn: 900, user}
```

**Güvenlik önlemleri:** gizli anahtar ortam değişkeninde (`JWT_SECRET`), koda gömülü değil · token'ın imzası,
süresi ve `iss` alanı doğrulanır · refresh token'lar hash'li · kaba kuvvet sınırı · "yanlış şifre" ve
"böyle e-posta yok" aynı mesajı verir (hesap varlığı sızmaz) · CSRF kapalı, çünkü cookie değil Bearer token kullanılıyor.

**İncele:** `security/SecurityConfig.kt` → `security/TokenIssuer.kt` → `auth/session/SessionService.kt` →
`auth/AuthService.kt` → test: `SessionFlowTest.kt`.

---

## Aşama 6 — Hesap, profil, tercihler, Google ile giriş

**Ne geliştirildi?**
- E-posta doğrulama ve şifremi unuttum: tek kullanımlık, süreli, hash'li bağlantılar (`account_tokens`).
- Profil: isim, kullanıcı adı (benzersiz), dil, saat dilimi, avatar. Bildirim kategorileri, sessiz saatler,
  e-posta gizliliği.
- Şifre değiştirme, hesap silme, Google ile giriş, kullanım koşulları onayı.
- E-postadaki bağlantıların açtığı küçük web sayfaları ve Play'in istediği **web'den hesap silme** sayfası.

**Neden bu yöntem?**
- **Hesap varlığını sızdırmamak:** şifre sıfırlama isteği, e-posta kayıtlı olsun ya da olmasın hep `202` döner.
- **Spam koruması:** aynı türden bağlantı 60 saniyede bir gönderilebilir. Kontrol veritabanından yapılır,
  bu yüzden birden fazla sunucuda da çalışır.
- **Şifre sıfırlanınca/değişince tüm oturumlar kapanır:** eski şifreyi bilen kişi içeride kalmasın.
- **E-posta tarayıcıları bağlantıları önceden açar:** sayfayı açmak hiçbir şeyi değiştirmez, işlem düğmeye basınca olur.
- **`@Embedded`:** avatar ve tercihler aynı tablonun sütunları, ama Kotlin'de ayrı sınıflar (`Avatar`, `Preferences`).
  `User` sınıfı okunabilir kalıyor.
- **Hesap silme olayı (`AccountDeletingEvent`):** `AccountService` gruplardan haberdar değil. Olayı yayınlar,
  grup modülü dinler (`GroupAccountDeletionListener`). Yeni modüller (harcamalar) de aynı olayı dinleyecek.
  Dinleyiciler aynı transaction'da çalışır: bir şey hata verirse hiçbir şey yarım silinmez.
- **Google ile giriş:** uygulama Google'dan bir **ID token** alıp bize gönderir. Biz onu Google'ın açık
  anahtarlarıyla doğrularız: imza, `iss` (Google mı?), `aud` (bizim uygulamamız için mi?), süre.
  Aynı e-postalı hesap varsa bağlanır (Google e-postayı doğrulamış).
- **401 ile 403 ayrımı:** uygulama 401'i "oturumun bitti, çıkış yap" diye yorumlar. Bu yüzden "mevcut şifre yanlış"
  durumunda 403 döner.

**Teknolojiler:** Spring Mail (SMTP), Nimbus JOSE (Google token doğrulama), Spring Events.

**İncele:** `account/AccountService.kt`, `account/AccountTokenService.kt`, `user/ProfileService.kt`,
`auth/google/GoogleIdTokenVerifier.kt`, `web/AccountPagesController.kt`, test: `AccountFlowTest.kt`.

---

## Aşama 7 — Gruplar ve davetler

**Ne geliştirildi?** Grup oluşturma (7 tür), roller (sahip/yönetici/üye), üye çıkarma, rol değiştirme,
sahipliği devretme, ayrılma, grubu silme. Davet kodu, bağlantı ve QR (üçü de aynı kod) ve kullanıcı adıyla
kişiye özel davet.

**Neden bu yöntem?**
- **`GroupAccess` tek kapı:** gruba ait her işlem önce üyeliği kontrol eder. Üye değilsen **404**: 403 bile
  "böyle bir grup var" bilgisini verirdi. Grup verilerinin izolasyonu buna dayanıyor. Harcamalar ve görevler de
  aynı sınıfı kullanacak.
- **Davet önce önizleme, sonra kabul:** `GET /invites/{code}` hiçbir şeyi değiştirmez. Gruba eklenmek için
  `POST .../accept` gerekir.
- **Kötüye kullanım koruması:** kodlar 10 karakter, 31 harfli alfabeden (karışan 0/O, 1/I harfleri yok).
  Kullanıcı başına 15 dakikada 20 yanlış kod denemesinden sonra 429. Davetlerin süresi, kullanım limiti
  ve iptali var. Kişiye özel davet başkası tarafından kullanılamaz.
- **Üyelik satırı silinmez:** ayrılan kişinin satırı `LEFT` olur. İleride eski harcamalar o üyeye bağlı kalacak.
  Hesap silinirse `user_id` NULL olur ve kişi "Silinmiş kullanıcı" olarak görünür.
- **Veritabanı garantisi:** "grupta tek aktif sahip" kuralı kısmi benzersiz indeksle (`WHERE role='OWNER'`)
  veritabanında da korunuyor. Bu yüzden devirde önce eski sahip düşürülüp `flush` ediliyor.
- **Satır kilitleme:** üye limitinin (50) aynı anda katılan kişilerle aşılmaması için grup üyeleri
  `SELECT ... FOR UPDATE` ile kilitleniyor.
- **İlişki yerine id:** entity'ler `@ManyToOne` yerine `groupId`/`userId` tutuyor. Sorgular açık ve
  tahmin edilebilir oluyor, lazy-loading sürprizleri yaşanmıyor.

**Veri akışı (davetle katılım):**
```
Sahip: POST /groups/7/invites → kod "K7M2PQ9XRT", link https://.../join/K7M2PQ9XRT (QR = bu link)
Misafir: GET /invites/K7M2PQ9XRT → önizleme (grup adı, üye sayısı, davet eden)
Misafir: POST /invites/K7M2PQ9XRT/accept
  → kodu kilitle, geçerli mi? → üyeleri kilitle, limit/mevcut üyelik kontrolü → üye ekle, use_count+1
```

**İncele:** `group/GroupAccess.kt` → `group/GroupService.kt` → `group/InviteService.kt` →
`db/migration/V4__create_groups.sql` → test: `GroupFlowTest.kt` (birden fazla kullanıcıyla).

---

## Aşama 8 — Harcamalar, ödemeler, bakiyeler ve borç sadeleştirme

**Ne geliştirildi?** Harcama ekleme/düzenleme/silme (4 bölüşüm türü, birden fazla ödeyen), sayfalı harcama listesi,
üyeler arası ödeme kaydı ("Ali, Ceyda'ya 4.558,33 TL ödedi"), her üyenin bakiyesi ve grubu sıfırlayan **en az
ödeme önerisi**. Ayrıca borcu olan kişi gruptan ayrılamıyor.

**Neden bu yöntem?**
- **Para = `Long` kuruş.** `0.1 + 0.2` bilgisayarda tam olarak `0.3` etmez (ikili kayan nokta). Para hesabında bu
  kabul edilemez. 125,50 TL hem veritabanında hem API'de `12550` olarak geçer. `BigDecimal` de olurdu, ama tam sayı
  daha basit ve hızlı. Android tarafı da aynı sayıyı alıp yalnızca ekranda biçimlendirecek.
- **Kuruş paylaştırma: "en büyük kalan" yöntemi** (`SplitCalculator.allocate`). 100,00 TL'yi 3'e bölünce
  33,33 + 33,33 + 33,33 = 99,99 eder ve 1 kuruş kaybolur. Önce herkese aşağı yuvarlanmış payı veriyoruz, kalan
  kuruşları yuvarlamada en çok kaybedene dağıtıyoruz: 33,34 + 33,33 + 33,33. **Parçaların toplamı her zaman
  harcamanın tamamına eşit.** Bunu 2.000 rastgele örnekle test ettik.
- **Yüzdeler baz puan:** %12,5 → `1250`, toplam `10000`. Yine ondalık sayı yok.
- **Kişi başına tek satır (`expense_parts`), içinde hem `paid` hem `owed`.** "Kim ödedi" ve "kim ne kadar borçlu"
  için iki ayrı tablo yerine tek tablo. Birden fazla ödeyen, 4 bölüşüm türü ve "300 ödedim, payım 100" durumu
  aynı yapıyla çözülüyor.
- **Bakiye saklanmıyor, her seferinde hesaplanıyor.** `net = ödediği − payı + gönderdiği − aldığı`. Saklasaydık
  her harcama düzenlemesinde/silmesinde toplamı da güncellemek gerekirdi. Unutulan tek bir yer bakiyeyi kalıcı
  olarak bozardı, aynı anda gelen iki istek de birbirinin güncellemesini ezebilirdi. Toplamı veritabanı
  (`SUM ... GROUP BY`) üç küçük sorguyla yapıyor, harcama sayısı ne olursa olsun.
- **Borç sadeleştirme (`DebtSimplifier`):** kimin kime borçlu olduğu değil, yalnızca herkesin **net** bakiyesi
  önemli. A, B'ye 50; B, C'ye 50 borçluysa B'nin neti 0'dır ve A doğrudan C'ye öder (2 yerine 1 ödeme).
  Algoritma "açgözlü" (greedy): en çok borçlu olan, en çok alacaklı olana ödeyebildiği kadar öder, sonra tekrar.
  Her adımda en az bir kişi sıfırlandığı için n kişi en fazla n−1 ödemeyle kapanır. Gerçek minimumu bulmak
  NP-zor bir problem; uygulamaların çoğu bu yöntemi kullanıyor.
- **Para kayıtları `member_id` tutar, `user_id` değil.** Gruptan ayrılan ya da hesabını silen kişinin satırı
  kalıyor, eski harcamalar "Ali" veya "Silinmiş kullanıcı" olarak doğru görünmeye devam ediyor.
- **Ayrılma kontrolü ve bağımlılığın tersine çevrilmesi:** grup modülü finans modülünü tanımıyor. Grup
  modülü bir arayüz (`MembershipExitCheck`) tanımlıyor, finans modülü onu uyguluyor
  (`UnsettledBalanceExitCheck`). Spring bu arayüzü uygulayan tüm bean'leri `GroupService`'e liste olarak
  veriyor. İleride görevler modülü de "üstünde açık görev var" diye aynı yoldan kural ekleyebilir.
  **Bilinçli istisnalar:** yönetici birini çıkarınca ya da hesap silinince bu kontrol yok (Play kuralı: hesap
  silme engellenemez). Borç kaybolmuyor, bakiyede "(ayrıldı)" olarak görünmeye ve ödenebilmeye devam ediyor.

**Yetki kuralları:**

| İşlem | Kim yapabilir |
|---|---|
| Harcama/ödeme/bakiye görmek | Grubun her aktif üyesi |
| Harcama eklemek | Her aktif üye. Harcamadaki herkes **aktif** üye olmalı |
| Harcamayı düzenlemek/silmek | Ekleyen kişi veya sahip/yönetici |
| Ödeme kaydetmek | Ödeyen, alan veya sahip/yönetici. Yoksa herkes "X bana ödedi" yazıp kendi borcunu silebilirdi |
| Başka grubun üye id'sini kullanmak | 400, bilinmeyen id ile aynı mesaj (başka grupları yoklamak mümkün değil) |

**Güvenlik ve doğruluk önlemleri:** taşma (overflow) koruması. Her parça toplamdan küçük olmak zorunda,
`Math.multiplyExact` taşmada sessizce sarmak yerine hata veriyor. İki dev sayının toplamı taşıp tam
"doğru" sonuca denk gelmesin diye test bile var. Veritabanında `CHECK (amount > 0)`, `paid/owed ≥ 0`,
`from_member <> to_member`. Grup silinince tüm para kayıtları `ON DELETE CASCADE` ile gidiyor.

**Veri akışı (harcama ekleme):**
```
POST /groups/7/expenses {amount: 100000, paidBy: [Ali], split: EQUAL [Ceyda, Ali, Ayşe]}
 → Bean Validation (tutar aralığı, açıklama uzunluğu...)
 → GroupAccess.requireMember: arayan bu grubun aktif üyesi mi? (değilse 404)
 → splitExpense: aynı kişi iki kez var mı? herkes bu grubun aktif üyesi mi? ödenenler toplama eşit mi?
   → SplitCalculator: 33334 / 33333 / 33333
 → expenses'a 1 satır, expense_parts'a kişi başına 1 satır
 ← {..., split: [...], myNet: 66667}   (Ali'nin bu harcamadan alacağı)
```

**Testlerden öğrenilen iki ders:**
- **Test transaction'ı ile gerçek istek farklı davranabilir.** Testler tek bir transaction içinde çalışıp sonunda
  geri alınıyor. Hibernate `DELETE` komutunu hemen veritabanına göndermeyip bekletebiliyor ("flush" anına kadar).
  Grubu silen testte sonraki sorgu eski satırı gördü. Gerçek uygulamada her HTTP isteği kendi transaction'ını
  commit ettiği için bu sorun yok. Testte `entityManager.flush()` + `clear()` ile veritabanının gerçek hâline baktık.
- **Hibernate flush sırası:** bir flush'ta önce INSERT'ler, sonra DELETE'ler çalışır. Harcama düzenlerken eski
  satırları silip yenilerini eklediğimiz için `UNIQUE (expense_id, member_id)` patlardı. Çözüm: silme + `flush()`,
  sonra ekleme (`ExpenseService.update`'teki yorum).

**Teknolojiler:** Spring Data `Slice` (sayfalama, ekstra `COUNT(*)` sorgusu olmadan "sonraki sayfa var mı"),
JPQL `select new ...` projeksiyonu (toplamları doğrudan küçük bir Kotlin sınıfına doldurur), `PriorityQueue`
(borç sadeleştirmede her adımda en büyüğü seçmek için), Hamcrest `contains` (testlerde JSON liste karşılaştırma).

**İncele:** `finance/MoneyMath.kt` (saf mantık, önce bunu oku) → test: `MoneyMathTest.kt` →
`finance/ExpenseService.kt` (`splitExpense`) → `finance/BalanceService.kt` → `group/GroupMemberDirectory.kt`
(`MembershipExitCheck`) → `db/migration/V5__create_expenses_and_settlements.sql` → test: `FinanceFlowTest.kt`
(üç ev arkadaşıyla). Testlerin ortak altyapısı `support/ApiFlowTest.kt`'ye taşındı.

---

## Aşama 9 — Tekrarlayan faturalar

**Ne geliştirildi?** Kira, internet, abonelik gibi faturalar bir kez tanımlanıyor ("her ayın 1'i, 15.000 TL, Ceyda
ödüyor, eşit bölünsün"). Vadesi gelen her tekrar **normal bir harcamaya** dönüşüyor, hem fatura oluşturulurken
hem de saatte bir çalışan arka plan işiyle. Durdurma/devam ettirme, düzenleme, bitiş tarihi ve silme var.

**Yeni kavramlar:**
- **Zamanlanmış iş (`@Scheduled`):** şimdiye kadar her kod bir HTTP isteğiyle çalışıyordu. `RecurringBillScheduler`
  ise kimse çağırmadan, sunucu açıldıktan 1 dakika sonra ve sonra saatte bir çalışıyor (`@EnableScheduling`
  `AppConfig`'te). Testlerde kapalı (`application-test.yml`). Testler işi istedikleri anda kendileri çağırıyor.
- **Saat dilimi:** "Ayın 1'i" İstanbul'da New York'tan 8 saat önce başlıyor. Fatura, oluşturan kişinin saat
  dilimini saklıyor ve vadesi o dilimdeki "bugün"e göre geliyor. Testte aynı anda oluşturulan iki faturadan
  İstanbul'daki hemen harcamaya dönüşüyor, New York'taki dönüşmüyor.
- **Ay sonu tarihleri:** n. tekrar her zaman **başlangıçtan** sayılıyor: `start.plusMonths(n)`. Bir öncekinden
  sayılsaydı 31 Ocak → 28 Şubat → 28 Mart → 28 Nisan... diye kayardı. Başlangıçtan sayınca 31 Ocak → 28 Şubat →
  31 Mart → 30 Nisan oluyor. 29 Şubat'ta başlayan yıllık fatura diğer yıllarda 28 Şubat'a düşüyor.

**En önemli konu: aynı ay iki kez faturalanmamalı (idempotency).** Sunucu çökebilir, yeniden başlayabilir veya
ileride iki sunucu aynı anda çalışabilir. Üç katmanlı koruma var:
1. **Satır kilidi** (`SELECT ... FOR UPDATE`, `RecurringBillRepository.lockById`). Aynı faturayı işleyen ikinci
   sunucu, birincisi bitene kadar bekliyor.
2. **Kilitten sonra tekrar okuma.** İkinci sunucu kilidi aldığında takvim zaten ilerlemiş, vadesi gelmiş bir şey
   yok.
3. **Veritabanı kısıtı** `UNIQUE (recurring_bill_id, bill_occurrence)`. Yukarıdakiler bir hata yüzünden atlansa
   bile veritabanı ikinci kopyayı reddediyor. Bunu doğrudan deneyen bir test var. Anahtar olarak tarih değil
   **tekrar numarası** kullanılıyor: kullanıcı harcamanın tarihini değiştirebilir ama tekrar numarasını değiştiremez.

Harcamanın oluşturulması ve takvimin ilerlemesi **aynı transaction'da**: ya ikisi de oluyor ya hiçbiri.

**Diğer kararlar:**
- **Fatura başına ayrı transaction (`TransactionTemplate`):** bozuk tek bir fatura loglanıp geri alınıyor, diğer
  herkesin kirası yine oluşuyor. Neden `@Transactional` değil? Spring bu anotasyonu bir *proxy* üzerinden
  uygular. Aynı sınıfın içinden çağrılan metotta proxy atlanır ve anotasyon hiçbir şey yapmaz (klasik bir Spring
  tuzağı). `TransactionTemplate` transaction'ı açıkça, kod içinde açıyor.
- **Sunucu kapalı kaldıysa yetişme:** iki ay kapalı kaldıysa iki harcama birden oluşuyor (çalışma başına en fazla 24).
- **Duraklatılan aylar sonradan faturalanmıyor.** "Durdurduk" demek "o ay ödemedik" demek. Devam edince takvim
  bugünden sonraki ilk tekrara atlıyor.
- **Ayrılan üye:** faturadaki biri gruptan ayrıldıysa fatura onun adına borç yazmıyor, kendini `MEMBER_LEFT` ile
  durduruyor. Kişi faturadan çıkarılıp düzenlenince kendiliğinden yeniden başlıyor.
- **Sıklık ve başlangıç tarihi değiştirilemez:** bunlar değişirse eski tekrar numaraları anlamını yitirir. Yeni
  fatura oluşturmak daha güvenli ve anlaşılır.
- **Ortak kurallar tek yerde (`ExpenseSplitter`):** "ödenenler toplama eşit mi, herkes üye mi, yüzdeler 100 mü"
  kontrolleri `ExpenseService`'ten ayrı bir bileşene taşındı. Harcama da fatura da aynı kodu kullanıyor.
  Faturalarda gruptan ayrılmış kişiler hiç kabul edilmiyor, çünkü fatura geleceğe borç yazıyor.

**Testlerde zaman yolculuğu (`support/MutableClock.kt`):** projenin baştan beri `Instant.now()` yerine Spring'den
bir `Clock` istemesinin karşılığını burada aldık. Test, saati 31 Ocak 2027'ye kuruyor, sonra "şimdi 28 Şubat"
diyerek ileri alıyor. Üretim kodu farkı anlamıyor. Access token doğrulaması gerçek sistem saatini kullandığı
için saati ileri almak test kullanıcılarının oturumunu bozmuyor.

**Veri akışı (saatlik çalışma):**
```
RecurringBillScheduler (saatte bir)
 → findDueIds(UTC bugün + 1 gün)            aday faturalar (en ileri saat dilimi UTC+14)
 → her fatura için ayrı transaction:
     lockById (FOR UPDATE) → faturanın saat dilimine göre "bugün"
     → vadesi geldikçe: herkes hâlâ üye mi? (değilse MEMBER_LEFT) → Expense + ExpensePart'lar
       (recurring_bill_id, bill_occurrence) → moveTo(n+1) (bitiş tarihini geçtiyse next_due_on = NULL)
 → commit
```

**İncele:** `finance/BillEntities.kt` (`BillFrequency.occurrence`, `moveTo`) → `finance/RecurringBillRunner.kt`
(üç katmanlı koruma) → `finance/BillService.kt` (`restart`) → `finance/ExpenseSplitter.kt` →
`db/migration/V6__create_recurring_bills.sql` → test: `BillFlowTest.kt`, `support/MutableClock.kt`.

---

## Aşama 9.1 — Kod incelemesinde bulunan hatalar ve düzeltmeleri

Aşama 8 ve 9'u baştan okuyunca testlerin yakalamadığı yedi sorun çıktı. Hepsi "kod çalışıyor ama bir senaryoda
yanlış şey yapıyor" türünden. **Ders:** testler yalnızca düşündüğümüz senaryoları kontrol eder. Kodu "bu kuralı
kötü niyetli biri nasıl kullanır?" ve "zaman geçince ne olur?" sorularıyla yeniden okumak gerekiyor.

| # | Sorun | Düzeltme | Dosya |
|---|---|---|---|
| 1 | Ali, gruptan ayrılmış Ayşe'ye "ödedim" yazıp kendi borcunu ona aktarabiliyordu. Ayşe bunu göremiyordu bile | Ayrılmış biriyle ödeme kaydını yalnızca sahip/yönetici yapabilir | `SettlementService` |
| 2 | Bitmiş faturanın süresi uzatılınca aradaki tüm aylar bir anda borç olarak yazılıyordu | Takvim bugünden sonraki ilk tekrara atlıyor (devam ettirmedeki kuralla aynı) | `BillService.update`, `skipMissed` |
| 3 | Biri "ayrıl" derken aynı anda onu içeren harcama eklenirse borçla ayrılabiliyordu (yarış durumu) | Harcama, ödeme ve fatura üretimi de üye satırlarını kilitliyor. Ayrılma işlemiyle sıraya giriyorlar | `ExpenseSplitter`, `SettlementService`, `RecurringBillRunner` |
| 4 | 2099 veya 1900 tarihli harcama girilebiliyordu (liste sırasını sonsuza dek bozar) | Tarih son 5 yıl ile 1 yıl sonrası arasında olmalı. Fatura başlangıcı en fazla 1 yıl ileride | `FinanceRules.kt` |
| 5 | Aylık faturada artan kuruş her ay aynı kişiye gidiyordu | `allocate(..., rotate)`: her tekrarda sıra bir kişi kayıyor | `MoneyMath.kt`, `RecurringBillRunner` |
| 6 | Sınırsız harcama/fatura eklenebiliyordu (spam, saatlik işin yavaşlaması) | Kişi başı saatte 200 harcama ve 200 ödeme (429), grup başına 100 fatura (409) | `FinanceRules.kt`, `BillService` |
| 7 | Fatura hatasında "expense" yazıyordu | Mesaj kayıt türüne göre değişiyor | `ExpenseSplitter` |

**Kilitlerde sıra önemli (deadlock):** iki transaction aynı satırları farklı sırayla kilitlerse, her biri diğerinin
tuttuğu satırı bekleyerek sonsuza kadar kalabilir. PostgreSQL bunu fark edip birini hatayla durdurur. Bunu önlemek
için `lockAllForGroup` satırları her zaman `ORDER BY id` ile kilitliyor. Fatura işlemleri de her yerde önce
faturayı, sonra üyeleri kilitliyor.

**Dürüst not:** 3 numaralı yarış durumunun kendine ait bir testi yok. Kanıtlamak için iki thread'in tam aynı
anda belirli bir noktaya gelmesi gerekir, böyle bir test zamanlamaya bağlı olur ve güvenilmez. Gerekçe
`ExpenseSplitter.requireMembers`'taki yorumda yazıyor. Diğer altı düzeltmenin her birinin testi var (136 test).

---

## Aşama 10 — Görevler ve sırayla dönen ev işleri

**Ne geliştirildi?**
- **Görevler:** tek seferlik işler ("perdeyi tak"). İsteğe bağlı olarak birine atanıyor ve son tarih alıyor.
  Herkes "yapıldı" diyebiliyor (bulaşığı çoğu zaman başkası yıkar) ve kimin yaptığı kaydediliyor. Liste en yakın
  tarihten başlıyor, tarihsiz işler sonda.
- **Sıralı ev işleri (chore):** "Çöpü her pazartesi çıkar: Ceyda → Ali → Ayşe". Saatlik çalışma vadesi gelen işi
  sırası gelen kişiye görev olarak veriyor.
- **Puan tablosu:** son 30 günde kim kaç iş yaptı, kim kaç sırasını kaçırdı. İleride sanal ev ve avatarlar
  buradan beslenecek.

**Neden bu yöntem?**
- **Faturalarla aynı iskelet:** tekrar n = başlangıç + n gün/hafta/ay, satır kilidi, kilitten sonra tekrar okuma,
  `UNIQUE (chore_id, chore_occurrence)`. Aşama 9'da kanıtladığımız deseni yeniden kullandık.
- **Ama bir fark var: kaçan iş sonradan oluşturulmuyor.** Sunucu üç gün kapalı kaldıysa faturada üç ayın kirası
  borç olarak yazılmalı, çünkü para gerçekten borçlanıldı. Dünün bulaşığı ise artık yıkanamaz. Bu yüzden yalnızca
  bugünkü görev oluşuyor. Bir sonraki görev oluştuğunda hâlâ açık olan eski görev **MISSED** (kaçırıldı) oluyor.
  Böylece açık işler üst üste birikmiyor ve kimin sırasını kaçırdığı görünüyor.
- **Sıra göstergesi (`next_turn`):** sırayı `tekrar numarası % kişi sayısı` ile hesaplamak yerine "sıradaki kişinin
  konumu" saklanıyor. Ayrılan biri atlanınca sıra adil biçimde bir sonrakine geçiyor. Sıra değiştirilince de
  sıradaki kişi hâlâ listedeyse sıra yine onda kalıyor.
- **Ayrılanlar atlanıyor:** sırası gelen kişi gruptan ayrıldıysa bir sonraki aktif kişiye geçiliyor. Sıradaki
  herkes ayrıldıysa iş kendini durduruyor.
- **Sıra değiş tokuşu ayrı bir özellik değil:** görevin atanan kişisi görevi başkasına devredebiliyor.
  "Bu hafta sen çıkar, haftaya ben" böyle yapılıyor.
- **"Yapıldı"yı geri almayı yalnızca yapan kişi ya da yönetici yapabiliyor.** Yoksa biri başkasının emeğini puan
  tablosundan sessizce silebilirdi.

**Yeni kavram: olaylar (events) ile gevşek bağlılık.** Biri gruptan ayrılınca açık görevleri boşa çıkmalı ("herkes
yapabilir"). `GroupService` görevleri bilmiyor. Bir üyelik bittiğinde (ayrılma, çıkarılma, hesap silme)
`MemberDeactivatedEvent` yayınlıyor, `TaskService.onMemberDeactivated` bu olayı dinliyor. Aşama 8'deki
`MembershipExitCheck` ile karşılaştırınca:

| | `MembershipExitCheck` (arayüz) | `MemberDeactivatedEvent` (olay) |
|---|---|---|
| Amaç | "Ayrılabilir mi?" diye sormak, gerekirse **engellemek** | "Ayrıldı" diye haber vermek, **tepki** vermek |
| Ne zaman | İşlem yapılmadan önce | İşlem yapılırken (aynı transaction'da) |
| Örnek | Borçlu kişi ayrılamaz | Ayrılanın görevleri boşa çıkar |

**Ortak parçaların taşınması:** sayfalama (`PageResponse`), tarih ve saatlik limit kuralları `common/RecordRules.kt`'ye,
"kim değiştirebilir" kuralı ve `MemberRef` `group` paketine taşındı. Görevler bunları `finance`'ten alsaydı iki
alakasız modül birbirine bağlanırdı. Testlerdeki ortak "üç ev arkadaşı" kurulumu da `ApiFlowTest`'e taşındı.

**İncele:** `task/ChoreRunner.kt` (`createDue`: sıra seçimi ve MISSED) → `task/TaskService.kt` (yetkiler, puan
tablosu, olay dinleyicisi) → `task/ChoreService.kt` (sıra değişince sıradaki kişiyi korumak) →
`db/migration/V7__create_tasks_and_chores.sql` → test: `TaskFlowTest.kt`.

---

## Aşama 11 — Ortak alışveriş listesi

**Ne geliştirildi?** Grubun ortak listesi: ürün, miktar ("2 kg"), not, kategori. Liste market sırasına göre
geliyor (sebze → fırın → süt ürünleri → ... → temizlik). Ürün işaretlenebiliyor ve geri alınabiliyor, alınanların
geçmişi tutuluyor. En önemlisi **kasa (checkout):** "Şu ürünleri aldım, 245,90 TL ödedim, eşit bölelim" tek
istekte ürünleri "alındı" yapıyor ve tek bir harcama oluşturuyor.

**Neden bu yöntem?**
- **Ortak liste herkesindir:** listede bekleyen ürünü her üye ekleyip değiştirebiliyor, silebiliyor. Alınmış
  ürünler ise geçmiş (ve bir harcamanın parçası olabilir). Onları geri almak ya da silmek alan kişiye veya
  yöneticiye ait. Diğer modüllerdeki "ekleyen veya yönetici" kuralından bilinçli bir sapma, çünkü alışveriş
  listesi gerçek hayatta böyle kullanılıyor.
- **Aynı ürün iki kez olmasın:** iki kişi aynı anda "süt" eklerse ikisi de "listede yok" kontrolünden geçebilir.
  Son sözü veritabanındaki **kısmi benzersiz indeks** söylüyor: `(group_id, lower(name)) WHERE status='NEEDED'`.
  Kısmi, çünkü alınmış ürünler (geçmiş) tekrar edebilir. `lower()` sayesinde "SÜT" ile "süt" aynı sayılıyor.
  Hata mesajı Aşama 6'daki kullanıcı adı kontrolüyle aynı desende 409'a çevriliyor. Servisteki kontrol de aynı
  `lower()`'ı kullanıyor, böylece ikisi asla farklı karar vermiyor.
- **Kasa tek transaction'da:** önce ürünler **kilitleniyor**, sonra harcama `ExpenseService.create` ile
  oluşturuluyor. Bölüşüm, üyelik, tarih ve saatlik limit kuralları kopyalanmadan aynen uygulanıyor. Ürünler
  ancak bundan sonra "alındı" yapılıyor. Bölüşüm hatalıysa hiçbir ürün işaretlenmiyor. Kilit sayesinde aynı
  fişi iki kişi aynı anda giremiyor: ikincisi bekliyor, sonra ürünün artık bir harcamaya ait olduğunu görüp 409 alıyor.
- **Harcamaya bağlı ürün listeye geri dönemez:** dönebilseydi ürün alınmamış görünürken parası hâlâ birinin
  bakiyesinde olurdu. Önce harcama silinmeli. Harcama silinince ürün "alındı" olarak kalıyor, sadece bağlantı
  kopuyor (`ON DELETE SET NULL`).
- **Modüller arası yön:** alışveriş finansı kullanıyor (`shopping → finance`), finans alışverişi bilmiyor.
  Bağımlılıklar tek yönlü kaldığı sürece modüller ayrı ayrı anlaşılabilir ve test edilebilir.

**Windows'ta curl ile Türkçe karakter (öğrenilen ders):** `curl -d '{"name":"Süt"}'` Git Bash'te 400 verdi. Sorun
sunucuda değildi: Windows komut satırı argümanları eski kod sayfasına çevirip UTF-8 baytlarını bozuyordu.
Gövdeyi dosyadan gönderince (`--data-binary @body.json`) aynı istek çalıştı. Testler (MockMvc) bu yüzden
etkilenmiyor. Android uygulaması da gövdeyi doğrudan UTF-8 gönderecek.

**İncele:** `shopping/ShoppingService.kt` (`checkout`, `saveCheckingDuplicates`) →
`db/migration/V8__create_shopping_items.sql` (kısmi indeks) → test: `ShoppingFlowTest.kt`.

---

## Aşama 11.1 — Swagger UI (tıklanabilir API belgesi)

**Ne geliştirildi?** http://localhost:8080/swagger-ui.html adresinde, uygulamanın yapabildiği her işlemi (73 işlem,
10 bölüm) listeleyen bir sayfa. Her işlemde "Try it out" ile kod yazmadan istek gönderilebiliyor.

**Nasıl kullanılır?**
1. "Sign-up & sign-in" → `POST /auth/register` → Try it out → isim/e-posta/şifre gir → Execute.
2. Yanıttaki `accessToken`'ı kopyala → sayfanın üstündeki **Authorize** düğmesi → yapıştır.
3. Artık her işlem bu token'la çalışıyor: grup kur, harcama ekle, bakiyeye bak... Token 15 dakika geçerli,
   süresi dolunca tekrar `POST /auth/login`.

**Nasıl çalışıyor?** `springdoc-openapi` kütüphanesi uygulama açılırken controller'ları ve DTO'ları okuyup
**OpenAPI** formatında bir tanım üretiyor (`/v3/api-docs`, JSON). Swagger UI bu JSON'u güzel bir sayfaya çeviriyor.
Bu tanımın asıl faydası Android tarafında görülecek: aynı JSON'dan istemci kodu üretilebilir, ya da en azından
hangi alanın zorunlu olduğu, hangi değerlerin geçerli olduğu tek bir yerden okunabilir.

**Kararlar ve tuzaklar:**
- **Sürüm seçimi:** springdoc Spring Boot'un yönettiği bir kütüphane değil, sürümü biz seçiyoruz. En yeni sürüm
  (3.2.1) Spring Boot 4.2 için derlenmiş, biz 4.1.1'deyiz. Daha yeni bir Spring için yapılmış kütüphane açılışta
  patlayabilir. Bu yüzden 4.1 serisi için derlenmiş 3.1.1'i seçtik (her sürümün `pom` dosyasındaki `parent`
  sürümüne bakarak).
- **Jackson 2 / Jackson 3:** API'miz Jackson 3 kullanıyor, springdoc ise sınıfları hâlâ Jackson 2 ile okuyor.
  Jackson 2'nin Kotlin modülü olmadan belge, `val amount: Long`'un zorunlu olduğunu göremiyordu ve sadece
  `description`'ı zorunlu gösteriyordu. Belge yanlış olursa Android'i yanlış belgeye göre yazarız. Modülü
  ekledik, bir test de bunu kontrol ediyor.
- **Bölümler:** her controller'a `@Tag` eklendi. Bölüm sırası `OpenApiConfig`'teki `ApiTags.ORDER`'dan geliyor.
  E-posta bağlantılarının açtığı HTML sayfaları API değil, `@Hidden` ile gizlendi.
- **Güvenlik:** belge sayfaları token istemiyor (okumak serbest, işlemi denemek yine token ister).
  Canlı sunucuda `API_DOCS_ENABLED=false` yapılmalı. API'nin tam haritasını herkese vermenin bir faydası yok.
  Kapalıyken bu adresler 404 döner.

**İncele:** `common/OpenApiConfig.kt`, `security/SecurityConfig.kt` (açık yollar), `application.yml` (`springdoc`),
test: `web/ApiDocsTest.kt`.

---

## Aşama 11.2 — İkinci kod incelemesi

| # | Sorun | Düzeltme |
|---|---|---|
| 1 | Aşama 9.1'deki kilit düzeltmesi yarım kalmıştı: harcama/ödeme **eklerken** üyeler kilitleniyordu ama **silerken** kilitlenmiyordu. Silme de bakiyeyi değiştirdiği için biri sıfır görünen bakiyeyle ayrılıp borçlu kalabiliyordu | `ExpenseService.delete` ve `SettlementService.delete` da aynı kilidi alıyor |
| 2 | `FinanceFlowTest` gerçek saati kullanırken sabit tarihler içeriyordu ("2026-12-10"). "En fazla 5 yıl önce" kuralı yüzünden Aralık 2031'de kendiliğinden kırılacaktı | Tarihler bugüne göre hesaplanıyor (`daysAgo(2)`) |
| 3 | `mine=true` sadece açık görevlerde çalışıyor, diğerlerinde sessizce yok sayılıyordu | Yapılmışlarda "benim yaptıklarım", kaçırılmışlarda "benim kaçırdıklarım" |
| 4 | `splitapp.billing.scheduler-enabled` ev işlerini de kontrol ediyordu (yanıltıcı ad) | `splitapp.scheduler.enabled` |
| 5 | Grup listesi her grup için 2 ek sorgu atıyordu (N+1 problemi, 30 grupta 61 sorgu) | Toplam 3 sorgu (`countActiveByGroupIds`, tek `GROUP BY`) |
| 6–7 | Kullanılmayan bir sorgu ve testte bir kopya yardımcı fonksiyon | Silindi |
| 8 | `PROJECT_CONTEXT.md` 4. aşamada kalmıştı ve yanlış bilgi veriyordu | Güncel belgelere yönlendiren bir nota çevrildi |

**Düzeltirken öğrenilen ders (2. madde):** ilk denemede test saatini sabitledim ("bugün 09:00"). Testlerin hepsi 401
verdi. Sebebi: access token'lar test saatiyle (09:00, 15 dk geçerli) üretiliyor, ama token doğrulaması gerçek sistem
saatini kullanıyor (o an 14:20). Token'lar daha doğarken süresi dolmuş oluyordu. Fatura ve görev testlerinde
saat **gelecekte** olduğu için bu sorun görünmemişti. Doğru çözüm saati sabitlemek değil, tarihleri bugüne göre
hesaplamaktı. **Genel kural:** bir testin sonucu, testin hangi gün çalıştığına bağlı olmamalı.

---

## Henüz yapılmayanlar (dürüst durum)

- **Backend 2. aşama tamamlandı.** Bilinçli olarak ertelenenler: envanter ("evde ne var"), grup başına birden fazla
  alışveriş listesi, fiş fotoğrafı yükleme. Finans tarafında çoklu para birimi (şu an her grup
  tek para biriminde) ve harcama geçmişi/aktivite akışı.
- **Finans tarafında bilinçli olarak ertelenenler:** aynı harcamayı iki kişi aynı anda düzenlerse sonuncusu
  kazanır (`@Version` ile iyimser kilit eklenebilir). Ödemeyi karşı tarafın onaylaması yok. Silinen harcama geri
  alınamıyor.
- **Android uygulaması:** hiç başlanmadı.
- **Bildirimler (FCM), dosya yükleme, engelleme ve raporlama, takvim, sanal yaşam alanı.**
- **Canlıya çıkış:** sunucu, alan adı, SMTP, Google OAuth istemcisi, Play Console. Bunların listesi
  `docs/PLAY_STORE_CHECKLIST.md`'de.
- Hesap silme sayfasındaki `privacy@splitapp.example` adresi **yer tutucu**; gerçek bir adresle değiştirilmeli.
