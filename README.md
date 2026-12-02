# CarBook — Car Rental Web Application

A server-side rendered car rental platform built with **Spring Boot 3**, **Spring Security**, **Spring Data JPA**, **PostgreSQL**, **Flyway** and **Thymeleaf**.
Customers browse cars, compare hourly / daily / monthly-leasing prices, book through a cart → checkout → (simulated) payment flow and receive email notifications. Administrators manage cars, prices, orders, users and site content from a dashboard.

> The user interface is in **Azerbaijani** (routes such as `/avtomobiller`, `/sifaris`, `/odenis`).
> Payments are **simulated** (provider `FAKE`); no real payment provider is integrated.

---

## Key Features

**Customers**
- Registration with a 6-digit **email OTP** (BCrypt-hashed, 10-minute expiry, 5 attempts, 60 s resend cooldown)
- Password reset by OTP + one-time token
- Car catalogue with category / segment filters, car details, reviews and rating distribution
- Pricing page: hourly / daily / leasing rates, percentage discounts, fuel surcharge; cars already booked for the selected dates are hidden
- Cart with price snapshots → checkout with locations, dates and times → simulated card payment with status polling (test card `4000 0000 0000 0002` is declined)
- HTML emails: order created, payment succeeded / failed, order approved / canceled / completed
- Order history, profile, avatar upload, password change; blog posts with tags, comments and replies; testimonials

**Administrators** (`/dashboard`)
- Revenue KPIs and charts (Chart.js), order management with filters and status changes (customer is emailed)
- CRUD for cars (image upload), categories, segments, pricing and discounts, locations, services, banners, testimonials, About and Contact pages
- Moderation of blogs, comments and reviews; contact inbox; user activation and role assignment (super admin)

**Roles:** `ROLE_USER` → `ROLE_ADMIN` → `ROLE_SUPER_ADMIN` (hierarchical).

---

## Booking consistency and concurrency

- **No double booking:** checkout locks the involved car rows (`PESSIMISTIC_WRITE`, ascending id order to avoid deadlocks) and re-checks overlapping active orders inside the same `READ COMMITTED` transaction. Active (car-blocking) statuses: `PENDING`, `PAID`, `PAYMENT_FAILED`, `APPROVED`.
- Re-activating a canceled/completed order (admin) goes through the same lock + re-check.
- **Payment finalization** never holds a transaction while talking to the provider: the provider result is obtained first, then applied in a short transaction (`PaymentFinalizationService`) that locks the **order row** — the same lock used by admin status changes, so the two serialize. A payment result is only applied to `PENDING` / `PAYMENT_FAILED` orders; otherwise the payment becomes `CANCELED`.
- Cart creation and "add to cart" are safe against double clicks / parallel tabs.
- Emails are rendered in the request and **delivered asynchronously** (`applicationTaskExecutor`); OTP emails stay synchronous so the user sees delivery errors.

## Security

- BCrypt passwords; password policy: at least 8 characters with a letter and a digit
- **CSRF protection enabled**; logout is `POST /cixis`
- **Login brute-force protection:** 5 failed logins per email (or 20 per IP) within 15 minutes lock further attempts for that period
- Rate limits: registration OTP (per IP and per email), password reset (per IP), contact form (per IP)
- Email change requires the current password; the previous address is notified
- Uploads accept only `jpg`, `jpeg`, `png`, `webp` (size-limited, random file names)
- Redirect targets taken from requests are restricted to in-app paths (no open redirects)
- Admin-entered "About" HTML is sanitized (jsoup `Safelist.basic()`)
- Post-login redirect returns to the originally requested page (only real page navigations are remembered)
- Ownership checks on orders, payments, cart items and blogs

> Rate limits and login-attempt counters are kept **in memory per application instance**. Behind a reverse proxy, configure `server.forward-headers-strategy` so the client IP is correct.

---

## Technologies Used

| Category | Technology |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 3.5.8 — Spring MVC, Spring Security, Spring Data JPA (Hibernate), Bean Validation, Spring Mail |
| Database | PostgreSQL, Flyway migrations |
| Views | Thymeleaf, Thymeleaf Layout Dialect, Thymeleaf Spring Security extras |
| Frontend assets | Bootstrap 4, jQuery, SB Admin 2 (admin), Chart.js |
| Libraries | Lombok, ModelMapper, jsoup |
| Build / tooling | Maven, Docker, GitHub Actions |
| Testing | JUnit 5, Mockito, Spring Boot Test, Spring Security Test, Testcontainers |

---

## Architecture

Layered **monolithic MVC** application: controllers render Thymeleaf views, services hold the business logic, Spring Data JPA repositories access PostgreSQL. Two JSON endpoints support the availability check and payment status polling.

```mermaid
flowchart LR
    Browser --> Security["Spring Security<br/>form login · CSRF · roles"]
    Security --> Web["controller/web<br/>public & customer pages"]
    Security --> Dash["controller/dashboard<br/>admin panel"]
    Security --> Api["JSON endpoints"]
    Web & Dash & Api --> Services["services"]
    Services --> Repos["Spring Data JPA"] --> DB[(PostgreSQL + Flyway)]
    Services --> Storage["File storage<br/>/uploads/**"]
    Services --> Mail["Email (SMTP, async delivery)"]
```

**Order flow**

```
Cart (price snapshot) → Checkout (car rows locked, overlap re-checked) → Order PENDING → Payment PROCESSING
   → SUCCEEDED → Order PAID → (admin) APPROVED / CANCELED / COMPLETED
   → FAILED    → Order PAYMENT_FAILED (can be paid again)
```

---

## Project Structure

```
src/main/java/com/example/demo
├── config/          # SecurityConfig, WebConfig, startup runners (super admin, legacy blog backfill)
├── security/        # UserDetailsService, login-attempt protection, rate limiter
├── controller/      # web/ (public + customer), dashboard/ (admin), api/
├── services/        # interfaces, impl/, admin/, storage/
├── repository/      # Spring Data JPA repositories (incl. locking queries)
├── model/           # JPA entities and enums
├── dto/             # form and view DTOs
├── exception/       # CarUnavailableException
└── util/            # AfterCommit, SafeRedirect, HtmlSanitizer, SlugUtil
src/main/resources
├── db/migration/    # Flyway: V1 baseline schema, V2 roles
├── templates/       # Thymeleaf views (public, auth, dashboard, payment, mail, error)
└── static/          # CSS/JS/fonts/images
.github/workflows/ci.yml   # tests + Docker image build
```

---

## Database

PostgreSQL schema managed by **Flyway** (`src/main/resources/db/migration`); Hibernate only validates it (`ddl-auto=validate`).

- `V1__baseline_schema.sql` — full schema (26 tables)
- `V2__seed_roles.sql` — `ROLE_USER`, `ROLE_ADMIN`, `ROLE_SUPER_ADMIN`

Databases created earlier by Hibernate (before Flyway) are **baselined at V1** automatically (`spring.flyway.baseline-on-migrate=true`), so only newer migrations run on them. Schema changes are added as new `V3__…sql` files.

```mermaid
erDiagram
    USERS ||--o{ USER_ROLES : has
    ROLES ||--o{ USER_ROLES : grants
    USERS ||--|| CARTS : owns
    CARTS ||--o{ CART_ITEMS : contains
    CARS  ||--o{ CART_ITEMS : "added as"
    USERS ||--o{ ORDERS : places
    ORDERS ||--o{ ORDER_ITEMS : contains
    CARS  ||--o{ ORDER_ITEMS : "rented as"
    ORDERS ||--o{ PAYMENTS : "paid by"
    CAR_CATEGORIES ||--o{ CARS : groups
    CAR_SEGMENTS ||--o{ CARS : classifies
    CARS  ||--|| CAR_PRICING : priced_by
    CARS  ||--o{ CAR_REVIEWS : receives
    BLOGS ||--o{ BLOG_COMMENTS : has
    BLOG_COMMENTS ||--o{ BLOG_COMMENTS : replies
    BLOGS ||--o{ BLOG_TAGS : tagged
    TAGS  ||--o{ BLOG_TAGS : labels
```

---

## Configuration

**No credentials are stored in the repository.** `application.properties` only contains placeholders; real values
come from environment variables, from a local `.env` file (used by `docker compose`) or from an untracked
`application-local.properties` in the project directory. Both local files are in `.gitignore`.
Copy [`.env.example`](.env.example) to start.

| Environment variable | Description |
|---|---|
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | PostgreSQL connection (default URL `jdbc:postgresql://localhost:5432/CarBook`) |
| `POSTGRES_PASSWORD` (`POSTGRES_USER`, `POSTGRES_DB` optional) | Password of the PostgreSQL container in `compose.yaml` |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | SMTP server (default host `smtp.gmail.com:587`; for Gmail use an app password) |
| `APP_MAIL_FROM`, `APP_MAIL_ADMIN` | Sender address; address for admin notifications and contact messages |
| `APP_BASE_URL` | Base URL used in email links (default `http://localhost:8080`) |
| `APP_UPLOAD_DIR` | Directory for uploaded images, served at `/uploads/**` (default `./uploads`) |
| `APP_BOOTSTRAP_SUPER_ADMIN_EMAIL` | Optional: this (already registered) account gets `ROLE_ADMIN` + `ROLE_SUPER_ADMIN` on startup |
| `SPRING_JPA_SHOW_SQL` | `true` to log SQL (default `false`) |

Example `application-local.properties` (alternative to environment variables, e.g. for IntelliJ):

```properties
spring.datasource.username=change-me
spring.datasource.password=change-me
spring.mail.username=you@example.com
spring.mail.password=your-app-password
app.mail.from=you@example.com
app.mail.admin=you@example.com
```

Registration requires a working SMTP server (accounts are created only after OTP verification).

---

## Running

**Prerequisites:** JDK 17+, Maven, PostgreSQL (or Docker), an SMTP account.

```bash
mvn spring-boot:run
```
Then open <http://localhost:8080>. Flyway creates (or baselines) the schema on startup.

**First administrator:** register through the UI, then start the application once with
`APP_BOOTSTRAP_SUPER_ADMIN_EMAIL=<that email>`. The roles are seeded by migration `V2`.

**Docker image:**
```bash
docker build -t carbook .
```
```bash
docker run -p 8080:8080 -e SPRING_DATASOURCE_URL=jdbc:postgresql://<host>:5432/<db> -e SPRING_DATASOURCE_USERNAME=<user> -e SPRING_DATASOURCE_PASSWORD=<password> -v carbook-uploads:/app/uploads carbook
```
(Multi-stage Maven build, `eclipse-temurin:17-jre` runtime, non-root user; uploads in `/app/uploads`.)

**Simulated payment:** any 13–19 digit card number, expiry `MM/YY`, 3–4 digit CVC; `4000 0000 0000 0002` is declined.

---

## Testing

```bash
mvn test
```

Integration tests run against a **real PostgreSQL**:
- with Docker available, Testcontainers starts `postgres:16-alpine` automatically;
- without Docker, point them to a **disposable** database: `CARBOOK_IT_DB_URL`, `CARBOOK_IT_DB_USERNAME`, `CARBOOK_IT_DB_PASSWORD`;
- if neither is available, the integration tests are skipped.

The suite (130 tests) covers, among others: concurrent checkouts and deadlock-free locking, payment finalization vs. admin cancellation races, CSRF, login lockout, rate limits, upload validation, open redirects, HTML sanitizing, safe hard deletes, error pages, Flyway migrations, and N+1 regression guards (statement counts must not grow with the number of rows).

GitHub Actions (`.github/workflows/ci.yml`) runs `mvn verify` and builds the Docker image on every push and pull request.

---

## Known limitations

- Payments are simulated; there is no real payment provider, refund or webhook handling.
- Unpaid `PENDING` orders keep their cars reserved until they are canceled (no automatic expiry).
- Rate limiting is in memory (single instance).
- Open-session-in-view is enabled (Spring Boot default).
