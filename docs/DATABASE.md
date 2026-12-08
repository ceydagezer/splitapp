# Veritabanı şeması

PostgreSQL 17. Şemayı yalnızca Flyway değiştirir (`backend/src/main/resources/db/migration`);
Hibernate sadece kontrol eder (`ddl-auto: validate`). Uygulanmış bir migration asla değiştirilmez.

| Migration | İçerik |
|---|---|
| `V1__create_users.sql` | `users` |
| `V2__create_refresh_tokens.sql` | `refresh_tokens` |
| `V3__user_profile_and_account_tokens.sql` | `users`'a profil/tercih sütunları, `account_tokens` |
| `V4__create_groups.sql` | `groups`, `group_members`, `group_invites` |

## İlişkiler

```
users 1──* refresh_tokens        (ON DELETE CASCADE)
users 1──* account_tokens        (ON DELETE CASCADE)
users 1──* group_members         (ON DELETE SET NULL → "Silinmiş kullanıcı")
groups 1──* group_members        (ON DELETE CASCADE)
groups 1──* group_invites        (ON DELETE CASCADE)
users 1──* group_invites.created_by (SET NULL) / invitee_user_id (CASCADE)
```

## users
| Sütun | Tip | Not |
|---|---|---|
| id | BIGINT identity | PK |
| name | VARCHAR(100) | |
| email | VARCHAR(255) UNIQUE | küçük harfe çevrilmiş |
| password_hash | VARCHAR(255) NULL | bcrypt (cost 12); yalnızca Google ile girenlerde NULL |
| username | VARCHAR(30) UNIQUE NULL | küçük harf, `[a-z0-9_.]{3,30}` |
| email_verified_at, terms_accepted_at | TIMESTAMPTZ NULL | |
| google_subject | VARCHAR(255) UNIQUE NULL | Google hesabının değişmez kimliği |
| locale, time_zone | VARCHAR | `tr`/`en`, IANA saat dilimi |
| avatar_* | INTEGER / VARCHAR(7) | ten, saç, saç rengi, kıyafet rengi, aksesuar |
| notify_expenses, notify_payments, notify_tasks, notify_shopping, notify_invites | BOOLEAN | bildirim kategorileri |
| quiet_hours_start, quiet_hours_end | TIME NULL | sessiz saatler (gece yarısını geçebilir) |
| show_email_to_groups | BOOLEAN | grup üyelerine e-posta görünsün mü |
| created_at | TIMESTAMPTZ | |

## refresh_tokens
Oturumlar. Ham token yalnızca cihazda durur; burada **SHA-256 hash'i** saklanır.
`family_id` = bir girişten doğan token zinciri; kullanılmış bir token tekrar gelirse tüm aile iptal edilir.
Sütunlar: `user_id`, `token_hash` (UNIQUE), `family_id` (UUID), `expires_at`, `revoked_at`, `created_at`.

## account_tokens
E-posta doğrulama (24 saat) ve şifre sıfırlama (30 dk) bağlantıları. Tek kullanımlık, hash'li.
Sütunlar: `user_id`, `purpose`, `token_hash` (UNIQUE), `expires_at`, `used_at`, `created_at`.

## groups
`name` (≤60), `type` (HOUSEMATES, ROOMMATES, FAMILY, COWORKERS, COUPLE, TRAVEL, CUSTOM),
`currency` (ISO 4217, varsayılan TRY), `members_can_invite`, `created_at`.

## group_members
Grup bitene kadar **silinmez** (ileride harcamalar üyeye bağlanacak).
`group_id`, `user_id` (NULL = hesabı silinmiş), `role` (OWNER/ADMIN/MEMBER), `status` (ACTIVE/LEFT/REMOVED),
`joined_at`, `left_at`. Kısıtlar: `UNIQUE (group_id, user_id)`; kısmi benzersiz indeks ile
**grup başına en fazla bir aktif OWNER** (veritabanı seviyesinde garanti).

## group_invites
`code` (10 karakter, UNIQUE), `created_by`, `invitee_user_id` (NULL = paylaşılabilir kod; dolu = kişiye özel davet),
`expires_at`, `max_uses`, `use_count` (CHECK 0 ≤ use_count ≤ max_uses), `revoked_at`, `created_at`.

## Planlanan (henüz yok)
Harcamalar ve paylar, ödemeler/borç kapatma, faturalar, görevler, alışveriş listesi ve envanter, bildirim
cihaz kayıtları (FCM), dosya ekleri (fiş/dekont), engelleme ve içerik raporlama.
