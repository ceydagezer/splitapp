# SplitApp

A shared-living app for housemates, families, couples and travel groups: groups with invitations,
shared expenses and bills, tasks, shopping lists — and an interactive virtual home.

> **Status (2026-12-08):** Backend phase 1 is done: accounts, sessions, profiles and groups,
> with integration tests. Expenses, tasks, shopping, the Android app and Play Store
> release are **not built yet**. See [LEARNING.md](LEARNING.md) for what exists and why.

```
SplitApp/
  backend/                     Kotlin + Spring Boot REST API
  docker-compose.yml           PostgreSQL for local development
  docs/DATABASE.md             Database schema
  docs/PLAY_STORE_CHECKLIST.md Google Play requirements (checked 2026-12-08) and manual steps
  LEARNING.md                  What was built in each stage, why, and which files to study (Turkish)
  LEARNING_NOTES.md            Earlier concept notes, stages 0-3 (Turkish)
  PROJECT_CONTEXT.md           Earlier architecture notes (Turkish)
```

## Tech stack

Kotlin 2.3 · Java 21 · Spring Boot 4.1 · Spring Security (OAuth2 resource server, JWT) ·
Spring Data JPA (Hibernate) · Bean Validation · Flyway · PostgreSQL 17 · Gradle (Kotlin DSL) · JUnit + MockMvc

## Running the backend locally

Requirements: JDK 21 and Docker Desktop.

1. Start the database (from the project root): `docker compose up -d`
2. Start the server: `cd backend && ./gradlew bootRun`
   (or run `main` in `SplitAppApplication.kt` from IntelliJ IDEA)
3. Check http://localhost:8080/health → `{"status":"ok"}`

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
