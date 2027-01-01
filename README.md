# Household Finance Tracker

A shared household tool for spending, subscriptions, insurance and health claims. Bills arrive as photos or manual entries, statements and billing emails are matched to them, and a weekly digest shows earnings, spending, anomalies and renewals.

Status: **M0** done, **M1** mostly done (M1a CSV parsers, M1b ingestion foundation, M1c learned CSV layouts, M1d Chase PDF statements, M1f bill and receipt photos, opt-in AI photo reading, PDF bills with or without a text layer). Still open in M1: PDF statement layouts for other banks. A thin REST layer and one upload page (bill and receipt photos, PDF bills, plus answering statement questions) now run locally; there is no login or full UI yet (M3/M8). Specification: [`docs/spec.md`](docs/spec.md).

## Layout

| Path | Contents |
|---|---|
| `core/` | Java 21, Spring Boot, Flyway. Business logic, persistence, REST and MCP (later). |
| `core/src/main/resources/db/migration/` | Versioned PostgreSQL migrations. |
| `agent/` | Python, LangGraph. Calls core through MCP tools only (M4). |
| `docs/spec.md` | Phase 1 specification. |
| `CLAUDE.md` | Rules for AI-assisted development in this repo. |
| `docker-compose.yml` | Local PostgreSQL (pgvector) for development. |
| `.github/workflows/ci.yml` | CI: Java build and tests against PostgreSQL, Python tests. |

## Run locally

```bash
docker compose up -d db                 # PostgreSQL on 127.0.0.1:5432

cd core && mvn verify                   # builds, applies all migrations, runs the context test
# Bill and receipt photos need the Tesseract program installed: brew install tesseract (Mac) or apt-get install tesseract-ocr

cd agent && pip install -r requirements-dev.txt && pytest
```

### Run the app (local only)

Sign-in is on by default (M3). Start the app, open <http://localhost:8080/login.html> and either create the first account (only possible while no account exists) or, if you already made a member by SQL before sign-in existed, open "I already have an account from before sign-in existed" and set a first password for that email (this works only on the computer that runs the app, and only for an account with no password yet). Passwords need 10 or more characters. The app still listens on `127.0.0.1` only (set `BIND_ADDRESS` to change that, and do not on a shared network: there is no HTTPS yet). `AUTH_REQUIRED=false` switches sign-in off and brings back the old behaviour of acting as the first member, which is only safe on your own computer. A new household is created with this SQL instead if you prefer:

```sql
-- docker compose exec db psql -U household -d household
INSERT INTO households (name) VALUES ('Home');
INSERT INTO app_users (household_id, email, display_name, password_hash)
VALUES ((SELECT max(id) FROM households), 'you@example.com', 'You', 'not-a-login-yet');
```

(then claim it on the sign-in page as above).

Then `cd core && mvn spring-boot:run` and open <http://localhost:8080/> (the home page) and, for adding a bill, <http://localhost:8080/upload.html>. Pick a bill or receipt photo, or a bill PDF (picking a PDF turns off the AI checkbox automatically — AI reading is photo-only), optionally tick "Also read with AI" (needs `OPENAI_API_KEY`, see below), check the values against the paper and press Save. Endpoints: `POST /api/documents` (photo upload), `POST /api/documents/pdf-bill` (PDF bill upload, text-layer or scanned), `POST /api/documents/{id}/confirm`, `POST /api/documents/{id}/cancel`, `GET /api/categories`, `GET /api/questions`, `POST /api/questions/{id}/answer`, `POST /api/imports/{id}/cancel`. Everything is checked again in Java on confirm; the upload step stores nothing in `transactions`.

Local credentials in `docker-compose.yml` and `application.yml` are for development only. Production secrets come from AWS Secrets Manager.

## Decisions so far

- **UI:** React with Vite (M8). Not started.
- **OCR and extraction:** Hybrid. Tesseract and PDF text run locally by default. AI extraction is opt-in (off by default) for hard layouts, because documents would leave the machine. Anything unclear is asked of the user, never guessed. Manual entry is the fallback.
- **AI photo reading (opt-in):** OpenAI. Set `OPENAI_API_KEY` to turn it on; with no key, the checkbox on the upload page stays disabled. Only the one photo the user ticks the box for is sent, never logged. It only fills a value the local (Tesseract) reading left blank or could not settle; it never overrides a value already read locally, and every value still goes through the same Java checks before it can be saved. A photo whose OCR text has something shaped like a full card number (either grouped in 4s, or 13–19 digits on a line with a card/account word) is not sent, because the picture itself cannot be redacted. Re-picking the same photo while it is still unconfirmed resumes that same upload instead of being refused, and AI reading is tried at most once per upload (`ai_attempted`, V8) so retrying does not pay for a second call; a failed attempt (network, timeout) does not count against that limit. The model is a setting (`household.ai.model` / `AI_MODEL`, default `gpt-4o-mini`) since available models differ by account.
- **Deployment:** Deferred to M9. Local Docker Compose until then.
- **Plaid:** Not in v1. CSV statement upload first.

## M1 progress

- `core/.../statement/`: `ChaseCheckingParser` and `CitiCostcoVisaParser` turn bank CSVs into `StatementLine`s with an idempotency fingerprint (`external_ref`). Strict header check, 2-decimal money, no file contents in error messages.
- `V2__external_ref_uniqueness_without_account.sql`: fixes duplicate imports when `account_id` is NULL.
- **M1b** (`core/.../ingest/`): `ImportService` stages parsed lines, `Verifier` checks them in Java (running balance in either sort order, implausible dates), and anything unclear becomes a question for the user. Nothing reaches `transactions` until every question is answered; confirm, exclude a line, or correct an amount. Re-imports skip lines already saved, and the same file cannot be imported twice. Tables are in `V3__ingestion_staging.sql`.
- **Chase checking PDF statements** (`ChasePdfStatementParser`, `ChasePdfImporter`): text is extracted locally with Apache PDFBox. The statement is checked against its own printed totals (beginning balance + every line = ending balance, deposits total, first-line balance), against the account's last 4 digits, and against the previous statement for the same account (a missing month or a balance that does not join up becomes a question). Only the last 4 digits of the account number are kept. Scanned PDFs are not supported yet and are refused with a clear message.
- To check your own real statements without committing them: `REAL_STATEMENT_PDF="/path/one.pdf,/path/two.pdf" mvn -Dtest=RealStatementPdfTest test`. It prints only counts. Never commit real statements.
- **M1c** (V6): learned CSV layouts for other banks. A layout is saved once the user has confirmed it and is verified again on every import.
- **M1f: bill and receipt photos** (`core/.../document/`, V7 `document_imports`): a photo is read locally by the Tesseract program (run from Java, no AI service). `DocumentExtractor` proposes vendor, amount and date; `DocumentVerifier` checks them in Java (subtotal + tax = total, plausible dates, 2-decimal amounts); nothing is saved until the user confirms. Bills are saved as pending expenses dated on the due date, receipts as posted expenses on the purchase date. Only a hash and the proposed values are kept; the photo and its text are not stored.
  - Sideways and upside-down photos are rotated automatically; oversized photos are scaled down; photos with no readable amount or date are refused with nothing saved.
  - Each photo is read at three sizes. If the readings disagree on a total, subtotal, tax or date, no value is proposed and the note lists the candidates. A total that fits no subtotal-plus-tax reading is not proposed either.
  - Known limit: a digit misread that every reading repeats cannot be caught (for example 7.57 read as 7.67 on small thermal print). The user checks the proposal against the paper before confirming. Scans (for example from CamScanner, exported as JPG) read far better than camera photos.
  - To check your own photos without committing them: `HF_PHOTOS=/path/to/folder mvn -Dtest=RealPhotosCheckTest test`. It prints only amounts, dates and notes (`HF_SHOW_TEXT=<n>` prints a masked copy of photo n's text). Never commit real receipts.
- **PDF bills, text-layer or scanned** (`DocumentImportService.uploadPdfBill`, no new table): a bill downloaded as a PDF has its text extracted locally with the same PDFBox extractor already used for bank statements; that text is read and checked with the same `DocumentExtractor`/`DocumentVerifier`/confirm-before-save pipeline as a photo, staged in the same `document_imports` table. A PDF with no text layer (a scan) has its pages (up to 5) rendered to images locally with PDFBox instead and read by the same Tesseract OCR engine as a photo, so a scanned bill is read, not refused; a page that fails to render or read does not block the other pages. No picture is sent anywhere for either kind of PDF, so AI reading is not offered for a PDF bill. The same hash-based dedupe/resume rules apply: re-picking a still-pending PDF resumes it, only a committed one is refused.
- **Candidate picker:** when `DocumentExtractor` cannot settle on a value (two totals read, readings that disagree, a tax split that makes no total fit), the actual numbers or dates it saw are kept as plain candidates (`Extracted.candidates()` / `.fieldCandidates()`, surfaced on `DocumentOutcome.candidates()` and in the upload JSON response) instead of only naming them in a prose note. The upload page shows them as small buttons under the matching field; clicking one fills it in, so the user picks instead of retyping a number already read off the page. Nothing changes about what gets saved or checked — this only replaces "type what you see" with "click what was seen" for an already-ambiguous value.
- **M2a: categorization** (`core/.../category/`, V9 `category_rules`): spending gets a category only when a rule matches. A short built-in vendor list (groceries, pharmacies, utilities, streaming, gas and so on; ambiguous vendors like Walmart or Amazon are left out on purpose) and rules the household taught by correcting a category (learned rules win). A vendor with no matching rule stays uncategorized and is listed for the user; a category already set is never changed by a rule. REST: `GET /api/transactions/uncategorized`, `POST /api/categories/apply`, `PUT /api/transactions/{id}/category`.
- **M2b: anomalies** (`core/.../anomaly/`, V10 unique index on `anomaly_flags`): plain Java checks over saved expenses, run on demand. DUPLICATE (same vendor, amount, account and source within 3 days; the later charge is flagged), OUTLIER (a charge in the last 90 days more than 3 times the usual amount for its category, with at least 8 other charges in the category and at least 50 above usual; more than 6 times is HIGH), NEW_VENDOR (a vendor whose first charge is within 30 days of the newest transaction, in a household with at least 180 days of earlier history, so it stays quiet until there is enough data). Recent always means relative to the newest transaction, not the clock. Flags never repeat and a dismissed flag stays dismissed; reasons contain amounts and dates only. REST: `POST /api/anomalies/detect`, `GET /api/anomalies`, `POST /api/anomalies/{id}/dismiss`.
- **M2c: subscriptions** (`core/.../subscription/`, V11 adds `vendor_key`, `last_charge_on`, `canceled_on` to `subscriptions`): plain Java finds vendors charged on a steady rhythm for about the same amount: WEEKLY (4+ charges), MONTHLY (3+), ANNUAL (2+). Bills that vary a lot (power, water) are not subscriptions. Detection can be run again: it adds new ones, refreshes the amount and next renewal, and never changes a status the user set. A price change (at least 1.00 and 3%) is flagged as PRICE_CHANGE; a charge after the user marked a subscription cancelled is flagged HIGH as ORPHANED_AUTOPAY. Reasons contain amounts and dates only. REST: `POST /api/subscriptions/detect`, `GET /api/subscriptions` (with the monthly total of active ones), `POST /api/subscriptions/{id}/status`.
- **M2d: receipt-to-bank-line matching** (`core/.../match/`, V12 adds `transactions.matched_to_id` and `transaction_matches`): a receipt photo or manual entry and the bank line for the same purchase are one expense. Plain Java proposes pairs with the exact same amount, a bank date from 1 day before to 7 days after the receipt date, and agreeing vendor names; each receipt and line is used once, closest first. Nothing changes until the user confirms: confirming points the receipt at the bank line (anomaly and subscription checks then skip the receipt) and gives the line the receipt's category when it has none. Turned-down pairs are remembered and never proposed again; a confirmed pair can be undone the same way. REST: `POST /api/matches/propose`, `GET /api/matches`, `POST /api/matches/{id}/confirm`, `POST /api/matches/{id}/reject`.
- **M3: sign-in** (`core/.../auth/`, V13 `auth_sessions`): email and password. Passwords are stored as PBKDF2-HMAC-SHA256 hashes (600,000 rounds, random salt) using the JDK only, no extra library. A session is a random token in an HttpOnly, SameSite=Lax cookie (`HF_SESSION`, 14 days); only its SHA-256 hash is stored. `LocalIdentity.current()` now reads the session, so every controller and service is unchanged; with no valid session an API call gets 401. After 5 wrong passwords for an email within 10 minutes, sign-in is refused for that email until the oldest failure is more than 10 minutes old (kept in memory). Wrong email and wrong password give the same message. Registration is open only while no account exists; a signed-in member adds others. REST: `GET /api/auth/status`, `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/me`, `POST /api/auth/members`, `POST /api/auth/claim`. Pages: `/login.html`, and the upload page sends you there on a 401. Not done: HTTPS, password reset, 2FA, per-member roles.
- **M8a: home page** (`core/src/main/resources/static/index.html`; the upload page moved to `upload.html`): plain HTML and JavaScript, no build step. Shows what needs attention (proposed receipt-to-bank-line matches to confirm or turn down, and open flags to dismiss), the subscription list with the active monthly total and a status menu, and spending with no category (pick one and the app learns the vendor). A "Run checks" button runs categorization, matching, anomaly and subscription detection in turn. All server text is inserted as text, never as HTML. Not done: spending totals, charts, transaction list, React (the plan above still says React with Vite for a later rewrite).
- Not built yet: PDF statement layouts for other banks, re-verification after an amount correction, pending-to-cleared updates on re-import, a real login, statement upload through the web (needs an account picker), and the full UI (M3/M8).

## Verification status (M0)

- Schema: `V1__init_schema.sql` applied to PostgreSQL 16. Constraints checked: full card numbers rejected, duplicate statement lines rejected, negative amounts rejected.
- Core: Maven build and Spring context test are defined and run in CI. Not yet run end-to-end in this environment.
- Agent: placeholder package test passes; pytest runs in CI.
