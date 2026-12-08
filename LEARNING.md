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
`group` (gruplar, davetler), `security`, `mail`, `web` (e-posta sayfaları), `common` (ortak parçalar).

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

## Henüz yapılmayanlar (dürüst durum)

- **Backend 2. aşama:** harcamalar (kuruş cinsinden tam sayı), borç hesaplama ve sadeleştirme, faturalar,
  görevler, alışveriş listesi.
- **Android uygulaması:** hiç başlanmadı.
- **Bildirimler (FCM), dosya yükleme, engelleme ve raporlama, takvim, sanal yaşam alanı.**
- **Canlıya çıkış:** sunucu, alan adı, SMTP, Google OAuth istemcisi, Play Console. Bunların listesi
  `docs/PLAY_STORE_CHECKLIST.md`'de.
- Hesap silme sayfasındaki `privacy@splitapp.example` adresi **yer tutucu**; gerçek bir adresle değiştirilmeli.
