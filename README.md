# SplitApp

A shared-living app for housemates, families, couples and travel groups: groups with invitations,
shared expenses and bills, tasks, shopping lists — and an interactive virtual home.

> **Status (2026-12-12):** Backend phase 1 is done (accounts, sessions, profiles, groups), and backend
> phase 2 is done too: shared expenses, payments, balances, debt simplification, recurring bills, household
> tasks with rotating chores and a shared shopping list. The Android app and Play Store release are
> **not built yet**. See [LEARNING.md](LEARNING.md) for what exists and why.

```
SplitApp/
  backend/                     Kotlin + Spring Boot REST API
  docker-compose.yml           PostgreSQL for local development
  docs/DATABASE.md             Database schema
  docs/PLAY_STORE_CHECKLIST.md Google Play requirements (checked 2026-12-08) and manual steps
  LEARNING.md                  What was built in each stage, why, and which files to study (Turkish)
  LEARNING_NOTES.md            Earlier concept notes, stages 0-3 (Turkish)
  PROJECT_CONTEXT.md           Points to the documents above (Turkish)
```

## Tech stack

Kotlin 2.3 · Java 21 · Spring Boot 4.1 · Spring Security (OAuth2 resource server, JWT) ·
Spring Data JPA (Hibernate) · Bean Validation · Flyway · PostgreSQL 17 · springdoc-openapi (Swagger UI) ·
Gradle (Kotlin DSL) · JUnit + MockMvc

## Running the backend locally

Requirements: JDK 21 and Docker Desktop.

1. Start the database (from the project root): `docker compose up -d`
2. Start the server: `cd backend && ./gradlew bootRun`
   (or run `main` in `SplitAppApplication.kt` from IntelliJ IDEA)
3. Check http://localhost:8080/health → `{"status":"ok"}`
4. Try the API in the browser: http://localhost:8080/swagger-ui.html (sign up, press **Authorize**, paste the token)

On first start, Flyway creates the tables from `backend/src/main/resources/db/migration`.
Without `MAIL_HOST`, emails (verification and reset links) are printed to the log instead of sent.

## Running the tests

Tests use a separate database so they never touch development data. Create it once:

```
docker exec splitapp-db-1 createdb -U splitapp splitapp_test
```

Then `cd backend && ./gradlew test`. Docker must be running.

## API

All endpoints except those marked *public* need `Authorization: Bearer <accessToken>`.
Errors always look like `{"error": "message"}`.

| Area | Endpoints |
|---|---|
| Health | `GET /health` *(public)* |
| Sign-up / sign-in *(public)* | `POST /auth/register` · `/auth/login` · `/auth/google` · `/auth/refresh` · `/auth/logout` |
| Email & password *(public)* | `POST /auth/verify-email` · `/auth/password-reset/request` · `/auth/password-reset/confirm` |
| Web pages *(public)* | `GET /verify-email` · `/reset-password` · `/account-deletion` |
| My account | `GET/PATCH/DELETE /me` · `GET/PUT /me/preferences` · `POST /me/password` · `POST /me/email-verification` |
| Groups | `POST/GET /groups` · `GET/PATCH/DELETE /groups/{id}` · `POST /groups/{id}/leave` · `POST /groups/{id}/transfer-ownership` |
| Members | `PATCH/DELETE /groups/{id}/members/{memberId}` |
| Invitations | `POST/GET /groups/{id}/invites` · `DELETE /groups/{id}/invites/{inviteId}` · `POST /groups/{id}/invitations` · `GET /invites/{code}` · `POST /invites/{code}/accept` · `GET /me/invitations` · `POST /me/invitations/{id}/accept\|decline` |
| Expenses | `POST/GET /groups/{id}/expenses` (`?page=0&size=20`) · `GET/PUT/DELETE /groups/{id}/expenses/{expenseId}` |
| Payments | `POST/GET /groups/{id}/settlements` · `DELETE /groups/{id}/settlements/{settlementId}` |
| Balances | `GET /groups/{id}/balances` (everyone's net + the fewest payments that settle the group) |
| Recurring bills | `POST/GET /groups/{id}/bills` · `GET/PUT/DELETE /groups/{id}/bills/{billId}` · `POST /groups/{id}/bills/{billId}/pause\|resume` |
| Tasks | `POST/GET /groups/{id}/tasks` (`?status=OPEN\|DONE\|MISSED&mine=true`) · `GET/PUT/DELETE /groups/{id}/tasks/{taskId}` · `POST /groups/{id}/tasks/{taskId}/complete\|reopen` · `GET /groups/{id}/tasks/stats?days=30` |
| Chores (rotating) | `POST/GET /groups/{id}/chores` · `GET/PUT/DELETE /groups/{id}/chores/{choreId}` · `POST /groups/{id}/chores/{choreId}/pause\|resume` |
| Shopping list | `POST/GET /groups/{id}/shopping` · `GET /groups/{id}/shopping/bought` · `PUT/DELETE /groups/{id}/shopping/{itemId}` · `POST/DELETE /groups/{id}/shopping/{itemId}/bought` · `POST /groups/{id}/shopping/checkout` |

Money is always an integer in the currency's minor unit: **125.50 TL is sent and received as `12550`**.
Example expense (Ceyda paid 300.00 TL for three people, split equally):

```json
{"description":"Market","amount":30000,"category":"GROCERIES","date":"2026-12-10",
 "paidBy":[{"memberId":1}],
 "split":{"type":"EQUAL","parts":[{"memberId":1},{"memberId":2},{"memberId":3}]}}
```

Split types: `EQUAL` (no values), `EXACT` (value = amount), `PERCENTAGE` (value = basis points, 12.5% = `1250`,
total `10000`), `SHARES` (value = weight 1–1000). Several payers: `"paidBy":[{"memberId":1,"amount":20000},{"memberId":2,"amount":10000}]`.

Limits: dates within the last 5 years and at most 1 year ahead; 200 expenses and 200 payments per person per
hour (then `429`); 100 recurring bills per group.

A recurring bill takes the same fields plus `"frequency":"WEEKLY|MONTHLY|YEARLY"`, `"startDate"` and an optional
`"endDate"`. The server turns every due occurrence into a normal expense (on creation and in an hourly background run).

A chore (`{"title":"Trash","frequency":"DAILY|WEEKLY|MONTHLY","startDate":"2027-01-04","rotation":[1,2,3]}`) works the
same way, but creates a task for whoever's turn it is; a task still open when the next one is due becomes `MISSED`.

Shopping checkout turns bought items into one expense:
`{"itemIds":[4,7,9],"amount":24590,"split":{"type":"EQUAL","parts":[{"memberId":1},{"memberId":2}]}}`
(`paidBy` defaults to the caller, `date` to today, the description to the item names).

## Configuration

Every setting comes from an environment variable. Defaults are for local development only;
**secrets have no defaults and are never committed.**

| Variable | Purpose | Default |
|---|---|---|
| `PORT` | HTTP port | `8080` |
| `DATABASE_URL` / `DATABASE_USER` / `DATABASE_PASSWORD` | PostgreSQL | local Docker database |
| `JWT_SECRET` | Base64 HMAC key, ≥ 32 bytes (`openssl rand -base64 32`) | *empty → random key per start (dev only)* |
| `PUBLIC_BASE_URL` | Address used in email links | `http://localhost:8080` |
| `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` / `MAIL_FROM` | SMTP server | *empty → emails go to the log* |
| `GOOGLE_CLIENT_IDS` | Comma-separated Google OAuth client ids | *empty → Google sign-in answers 503* |
| `API_DOCS_ENABLED` | Swagger UI and `/v3/api-docs`; **set to `false` on a public server** | `true` |
