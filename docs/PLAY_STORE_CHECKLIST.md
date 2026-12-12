# Google Play yayın kontrol listesi

> **Politikaların kontrol tarihi: 8 Aralık 2026.** Aşağıdaki bilgiler bu tarihte resmî Google Play / Android
> sayfalarından okundu. Politikalar sık değişir: yayından önce her bağlantıyı tekrar kontrol et.
>
> Durum işaretleri: ✅ yapıldı · 🔧 kodda yapılacak (teknik iş) · 👤 senin yapman gereken manuel iş
> (Play Console, geliştirici hesabı, harici hizmet). Yapılmamış hiçbir madde ✅ olarak işaretlenmez.

## 1. Hedef API seviyesi
- Yeni uygulamalar ve güncellemeler **Android 16 (API 36) veya üstünü** hedeflemeli (31 Ağustos 2026'dan beri).
  Mevcut uygulamalar en az API 35.
- 🔧 Android uygulamasında `targetSdk = 36`, `compileSdk = 36`.
- Kaynak: https://developer.android.com/google/play/requirements/target-sdk ·
  https://support.google.com/googleplay/android-developer/answer/11926878

## 2. Android App Bundle ve uygulama imzalama
- Yeni uygulamalar **AAB** (`.aab`) olarak yüklenir. Play App Signing zorunlu. Yeni uygulamalarda Google
  "hibrit imzalama" ile kendi anahtarını üretir.
- Upload key'i sen üretir ve saklarsın (RSA ≥ 2048 bit). Kaybolursa Google sıfırlayabilir.
- **Google ile Giriş için:** Google Cloud Console'a yalnızca upload key'in değil, **Play'in uygulama imzalama
  anahtarlarının** SHA-1/SHA-256 parmak izleri de girilmeli.
- 👤 Upload keystore oluştur ve güvenli yerde yedekle (repoya **asla** koyma).
- 👤 Play Console > Protected with Play > Manage Play app signing'den parmak izlerini kopyala, Google Cloud'a ekle.
- 🔧 Release build'in imzalama bilgileri ortam değişkenleri / `keystore.properties` (git'e girmeyen) ile verilir.
- Kaynak: https://developer.android.com/guide/app-bundle ·
  https://support.google.com/googleplay/android-developer/answer/9842756

## 3. Data safety (Veri güvenliği) formu
- Kapalı/açık test ve üretimdeki her uygulama doldurmak zorunda. Hiç veri toplamasa bile.
- "Toplama" = verinin cihazdan çıkması (SDK'ların gönderdikleri dahil).
- Bizim için muhtemel veri türleri: Ad, E-posta, Kullanıcı kimlikleri, Fotoğraflar (fiş/dekont),
  Diğer kullanıcı içerikleri. Grup içi borç kayıtları "Other financial info" kapsamına girebilir
  (sayfa açıkça belirtmiyor; ihtiyatlı olarak beyan edilmesi önerilir).
- 👤 Play Console > App content > Data safety. Kaynak: https://support.google.com/googleplay/android-developer/answer/10787469

## 4. Hesap silme
- Uygulama içinde hesap + veri silme yolu **ve** uygulamayı kurmadan silme talebi yapılabilecek **web bağlantısı**
  zorunlu. Sadece "dondurma" yetmez; ilişkili veriler silinmeli.
- 🔧 Backend: hesap silme endpoint'i. 🔧 Android: Profil > Hesabı sil.
- 🔧/👤 Web silme talebi sayfası (herkese açık URL'de yayınlanmalı — hosting gerekir).
- Kaynak: https://support.google.com/googleplay/android-developer/answer/13327111

## 5. Kullanıcı tarafından oluşturulan içerik (UGC)
- Kullanım koşulları kabul edilmeden içerik oluşturulamamalı; koşullar uygunsuz içeriği tanımlayıp yasaklamalı.
- Belirli bir kullanıcı grubuyla sınırlı uygulamalarda bile **içerik ve kullanıcı raporlama** uygulama içinde olmalı.
  Bire bir etkileşim varsa **kullanıcı engelleme** gerekir.
- Grup harcamaları, görev metinleri, fiş fotoğrafları, avatarlar grup üyelerine göründüğü için UGC sayılmalı.
- 🔧 Kayıtta koşulları kabul etme, raporlama ve engelleme endpoint'leri + ekranları, moderasyon kuyruğu.
- Kaynak: https://support.google.com/googleplay/android-developer/answer/9876937

## 6. İzinler ve bildirimler
- Android 13+ (API 33) `POST_NOTIFICATIONS` çalışma anı izni gerektirir; bağlam içinde istenmeli.
- `USE_EXACT_ALARM` yalnızca alarm/saat veya takvim uygulamaları içindir ve Play beyanı ister → **kullanmıyoruz**.
  Hatırlatmalar için WorkManager / sunucu taraflı push (FCM) kullanılacak.
- Fiş/avatar fotoğrafı için **Photo Picker** kullanılacak; `READ_MEDIA_IMAGES` istenmeyecek (beyan gerekmez).
- Kaynak: https://developer.android.com/develop/ui/views/notifications/notification-permission ·
  https://support.google.com/googleplay/android-developer/answer/16558241

## 7. Finansal özellikler beyanı
- **Her uygulama için zorunlu form.** Finansal özelliği olmayan uygulamalar da doldurur.
- SplitApp gerçek para transferi, kredi, bankacılık sunmuyor; resmî sayfa harcama paylaşma uygulamalarını
  açıkça ele almıyor. Muhtemel cevap: "My app doesn't provide any financial features" — **karar senin**.
- 👤 Play Console > App content > Financial features. Kaynak: https://support.google.com/googleplay/android-developer/answer/13849271

## 8. Kapalı test (yeni kişisel hesaplar)
- 13 Kasım 2023 sonrası açılan kişisel hesaplar: en az **12 test kullanıcısı**, **14 gün kesintisiz** kapalı test,
  ardından Dashboard > "Apply for production". İnceleme genelde ≤ 7 gün.
- 👤 Test kullanıcılarını bul, kapalı test kanalını aç. Kaynak: https://support.google.com/googleplay/android-developer/answer/14151465

## 9. Uygulama erişimi (inceleme ekibine test hesabı)
- Giriş gerektiren uygulamalar için İngilizce, her zaman çalışan, 2FA/OTP gerektirmeyen test hesabı verilmeli.
- 👤 App content > Sign-in details. 🔧 Backend'de içi veri dolu bir demo hesabı oluşturma betiği.
- Kaynak: https://support.google.com/googleplay/android-developer/answer/15748846

## 10. İçerik derecelendirmesi
- Tüm uygulamalar IARC anketini doldurmalı; içerik değişirse tekrar doldurulur. Anket UGC'yi de sorar.
- 👤 App content > Content rating. Kaynak: https://support.google.com/googleplay/android-developer/answer/9898843

## 11. Gizlilik politikası
- Play Console'da **ve** uygulama içinde bağlantı. Geliştirici/iletişim bilgisi, toplanan veriler, paylaşım,
  güvenlik, saklama/silme politikası içermeli. Herkese açık, PDF olmayan, giriş gerektirmeyen HTTPS URL.
- 🔧 Politika metni taslağı (`docs/`), 👤 hukuki gözden geçirme ve yayınlama (hosting).
- Kaynak: https://support.google.com/googleplay/android-developer/answer/10144311

## 12. Varlık lisansları
- Kullanılan tüm ikon, görsel, font ve illüstrasyonların lisansı kaydedilmeli.
- 🔧 `docs/ASSET_LICENSES.md` (varlıklar eklendikçe doldurulacak).

## 13. Harici hizmetler (senin hesabın gerekir)
| Hizmet | Ne için | Durum |
|---|---|---|
| Google Play Console geliştirici hesabı | Yayın | 👤 |
| Google Cloud OAuth istemci kimliği | Google ile giriş | 👤 |
| E-posta gönderim hizmeti (SMTP) | E-posta doğrulama, şifre sıfırlama | 👤 |
| Firebase Cloud Messaging | Uygulama kapalıyken bildirim | 👤 |
| Backend + PostgreSQL hosting, alan adı, HTTPS | Canlı sunucu, gizlilik/silme sayfaları | 👤 |
| Dosya depolama (S3 uyumlu) | Fiş/dekont, avatar | 👤 (geliştirmede yerel disk) |

**Canlı sunucu ayarları (yayından önce):** `JWT_SECRET` (rastgele, ≥ 32 bayt) · `API_DOCS_ENABLED=false`
(Swagger kapalı) · `PUBLIC_BASE_URL` (HTTPS adresi) · `MAIL_*` · `GOOGLE_CLIENT_IDS` · `DATABASE_*`.
Tam liste README'deki "Configuration" tablosunda.
