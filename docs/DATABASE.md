# Veritabanı şeması

PostgreSQL 17. Şemayı yalnızca Flyway değiştirir (`backend/src/main/resources/db/migration`);
Hibernate sadece kontrol eder (`ddl-auto: validate`). Uygulanmış bir migration asla değiştirilmez.

| Migration | İçerik |
|---|---|
| `V1__create_users.sql` | `users` |
| `V2__create_refresh_tokens.sql` | `refresh_tokens` |
| `V3__user_profile_and_account_tokens.sql` | `users`'a profil/tercih sütunları, `account_tokens` |
| `V4__create_groups.sql` | `groups`, `group_members`, `group_invites` |
| `V5__create_expenses_and_settlements.sql` | `expenses`, `expense_parts`, `settlements` |
| `V6__create_recurring_bills.sql` | `recurring_bills`, `recurring_bill_parts`, `expenses`'a `recurring_bill_id` + `bill_occurrence` |
| `V7__create_tasks_and_chores.sql` | `chores`, `chore_rotation`, `tasks` |
| `V8__create_shopping_items.sql` | `shopping_items` |

## İlişkiler

```
users 1──* refresh_tokens        (ON DELETE CASCADE)
users 1──* account_tokens        (ON DELETE CASCADE)
users 1──* group_members         (ON DELETE SET NULL → "Silinmiş kullanıcı")
groups 1──* group_members        (ON DELETE CASCADE)
groups 1──* group_invites        (ON DELETE CASCADE)
users 1──* group_invites.created_by (SET NULL) / invitee_user_id (CASCADE)
groups 1──* expenses             (ON DELETE CASCADE)
expenses 1──* expense_parts      (ON DELETE CASCADE)
group_members 1──* expense_parts / settlements (from, to) / expenses.created_by_member
groups 1──* settlements          (ON DELETE CASCADE)
groups 1──* recurring_bills      (ON DELETE CASCADE)
recurring_bills 1──* recurring_bill_parts (ON DELETE CASCADE)
recurring_bills 1──* expenses    (ON DELETE SET NULL: fatura silinince oluşmuş harcamalar kalır)
groups 1──* tasks / chores       (ON DELETE CASCADE)
chores 1──* chore_rotation       (ON DELETE CASCADE)
chores 1──* tasks                (ON DELETE SET NULL: geçmiş ve puan tablosu kalır)
groups 1──* shopping_items       (ON DELETE CASCADE)
expenses 1──* shopping_items     (ON DELETE SET NULL: harcama silinince ürünler "alındı" olarak kalır)
```

Para tutan sütunlar ve kişiye işaret eden sütunlar hakkında iki kural:
- **Para her zaman `BIGINT` kuruş:** 125,50 TL = `12550`. Ondalıklı sayı (float/double) hiç kullanılmaz.
- **Para kayıtları kişiye `group_members.id` ile bağlanır, `users.id` ile değil.** Üyelik satırı gruptan ayrılınca
  ve hesap silinince de kaldığı için eski harcamalar doğru kişiyi göstermeye devam eder.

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
Grup bitene kadar **silinmez**, çünkü harcamalar ve ödemeler bu satıra bağlı.
`group_id`, `user_id` (NULL = hesabı silinmiş), `role` (OWNER/ADMIN/MEMBER), `status` (ACTIVE/LEFT/REMOVED),
`joined_at`, `left_at`. Kısıtlar: `UNIQUE (group_id, user_id)`; kısmi benzersiz indeks ile
**grup başına en fazla bir aktif OWNER** (veritabanı seviyesinde garanti).

## group_invites
`code` (10 karakter, UNIQUE), `created_by`, `invitee_user_id` (NULL = paylaşılabilir kod; dolu = kişiye özel davet),
`expires_at`, `max_uses`, `use_count` (CHECK 0 ≤ use_count ≤ max_uses), `revoked_at`, `created_at`.

## expenses
Bir harcama. `group_id`, `description` (≤100), `amount` (BIGINT kuruş, CHECK > 0), `currency` (oluşturulurken
gruptan kopyalanır), `category` (RENT, UTILITIES, GROCERIES, FOOD, TRANSPORT, HOUSEHOLD, ENTERTAINMENT, HEALTH,
OTHER), `split_type` (EQUAL, EXACT, PERCENTAGE, SHARES), `spent_on` (DATE, harcamanın yapıldığı gün), `note` (≤500),
`created_by_member`, `created_at`, `updated_at`. İndeks: `(group_id, spent_on DESC, id DESC)` (liste sırası).

## expense_parts
Bir harcamadaki **kişi başına bir satır**: `expense_id`, `member_id`, `paid` (bu kişinin ödediği), `owed` (bu
kişinin payı), `split_value` (kullanıcının girdiği değer: yüzde için baz puan, pay sayısı, tutar veya EQUAL için 1;
NULL = kişi sadece ödedi, bölüşüme dahil değil). Bir satır hem ödeyen hem pay sahibi olabilir.
Kurallar: `paid ≥ 0`, `owed ≥ 0`, `UNIQUE (expense_id, member_id)`. Σpaid = Σowed = `expenses.amount` kuralını
`ExpenseService` kaydetmeden önce kontrol eder.

Faturadan oluşan harcamalarda ayrıca `recurring_bill_id` ve `bill_occurrence` (faturanın kaçıncı tekrarı, 0'dan
başlar) dolu. **`UNIQUE (recurring_bill_id, bill_occurrence)`**: aynı tekrar iki kez harcamaya dönüşemez.
Elle eklenen harcamalarda ikisi de NULL (NULL'lar çakışmaz).

## recurring_bills
Tekrarlayan fatura (kira, internet...). Harcamayla aynı alanlar (`description`, `amount`, `currency`, `category`,
`split_type`, `note`) + takvim: `frequency` (WEEKLY/MONTHLY/YEARLY), `start_date`, `end_date` (NULL = süresiz),
`time_zone` (oluşturanın saat dilimi; "bugün" buna göre), `occurrences_created` (oluşturulmuş tekrar sayısı =
sıradaki tekrarın numarası), `next_due_on` (NULL = bitti), `paused_reason` (NULL = çalışıyor, BY_USER, MEMBER_LEFT),
`created_by_member`, `created_at`, `updated_at`. CHECK: `end_date ≥ start_date`.
n. tekrarın tarihi = `start_date + n × (hafta/ay/yıl)`. Her zaman başlangıçtan sayılır (31 Ocak → 28 Şubat → 31 Mart).
Kısmi indeks `(next_due_on) WHERE paused_reason IS NULL`: saatlik çalışmanın "hangi faturalar vadesi geldi?" sorusu.

## recurring_bill_parts
Faturanın kişi başı satırları, `expense_parts` ile aynı sütunlar (`paid`, `owed`, `split_value`).
Her tekrarda olduğu gibi `expense_parts`'a kopyalanır. `UNIQUE (bill_id, member_id)`.

## tasks
Yapılacak bir iş. `group_id`, `title` (≤100), `note` (≤500), `assignee_member` (NULL = herkes yapabilir), `due_on`
(NULL = tarihsiz), `status` (OPEN, DONE, MISSED), `completed_by_member`, `completed_at`, `chore_id` + `chore_occurrence`
(göreve dönüşmüşse), `created_by_member`, `created_at`.
Kısıtlar: `UNIQUE (chore_id, chore_occurrence)` (bir tekrar en fazla bir görev olur); CHECK: durum DONE ise kimin
ve ne zaman yaptığı dolu, değilse ikisi de boş.

## chores
Sırayla yapılan tekrarlayan iş. `title`, `note`, `frequency` (DAILY/WEEKLY/MONTHLY), `start_date`, `time_zone`,
`occurrences_created`, `next_due_on`, `next_turn` (sıradaki kişinin `chore_rotation` içindeki konumu), `paused`,
`created_by_member`, `created_at`, `updated_at`.

## chore_rotation
Sıra: `chore_id`, `position` (0, 1, 2...), `member_id`. `UNIQUE (chore_id, position)` ve `UNIQUE (chore_id, member_id)`.

## shopping_items
Grubun ortak alışveriş listesi (grup başına tek liste). `name` (≤100), `quantity` (serbest metin ≤30: "2 kg"),
`note` (≤200), `category` (PRODUCE, BAKERY, DAIRY, MEAT, PANTRY, FROZEN, DRINKS, SNACKS, CLEANING, PERSONAL_CARE,
OTHER; market sırası), `status` (NEEDED, BOUGHT), `added_by_member`, `added_at`, `bought_by_member`, `bought_at`,
`expense_id` (ödeme kaydedildiyse). CHECK: BOUGHT ise kimin ve ne zaman aldığı dolu.
**Kısmi benzersiz indeks** `(group_id, lower(name)) WHERE status = 'NEEDED'`: listede aynı ürün iki kez olamaz
(büyük/küçük harf fark etmez, "SÜT" = "süt"). Alınmış ürünler tekrar edebilir.

## settlements
İki üye arasındaki ödeme ("Ali, Ayşe'ye 150 TL ödedi"). `group_id`, `from_member`, `to_member`, `amount` (CHECK > 0),
`currency`, `paid_on`, `note` (≤200), `created_by_member`, `created_at`. CHECK: `from_member <> to_member`.

**Bakiye tablosu yok.** Her üyenin bakiyesi istek anında hesaplanır:
`net = Σpaid − Σowed + Σgönderilen − Σalınan` (üç `SUM ... GROUP BY` sorgusu).

## Planlanan (henüz yok)
Envanter (evde ne var), birden fazla alışveriş listesi, bildirim cihaz kayıtları (FCM), dosya ekleri
(fiş/dekont), engelleme ve içerik raporlama.
