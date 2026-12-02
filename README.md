# CarBook — Car Rental Web Application

CarBook is a **server-side rendered car rental web application** built with **Java 17** and **Spring Boot 3.5**.
Customers browse a car catalogue, compare hourly, daily and monthly-leasing prices, book cars through a
cart → checkout → payment flow and receive email notifications. Administrators manage cars, prices, orders,
users and site content from a separate dashboard.

> **Scope notes**
> - Pages are rendered on the server with **Thymeleaf**; this is not a REST API + SPA. The only JSON endpoints are the
>   availability check and the payment-status polling.
> - The user interface is in **Azerbaijani** (routes such as `/avtomobiller`, `/sifaris`, `/odenis`).
> - The public site uses a Bootstrap 4 based theme and the admin panel uses the **SB Admin 2** template.
> - **Payments are simulated** (provider `FAKE`). No real payment provider is integrated.

---

## Table of Contents

- [Features](#features)
- [Technology Stack](#technology-stack)
- [Architecture](#architecture)
- [Booking Consistency and Concurrency](#booking-consistency-and-concurrency)
- [Security](#security)
- [Database](#database)
- [Project Structure](#project-structure)
- [Configuration](#configuration)
- [Getting Started](#getting-started)
- [Testing](#testing)
- [Known Limitations](#known-limitations)

---

## Features

### Customers
- **Registration with email OTP**: 6-digit code, stored as a BCrypt hash, 10-minute expiry, 5 attempts, 60-second resend cooldown
- **Password reset** with OTP and a one-time token
- **Car catalogue** with category and segment filters, pagination, car details, related cars and paginated reviews
- **Pricing page** with hourly, daily and leasing rates, percentage discounts and a fuel surcharge; when dates are selected, cars that are already booked are hidden
- **Cart** with price snapshots → **checkout** (pick-up / drop-off location, dates, times) → **simulated card payment** with status polling
- **HTML emails**: order created, payment succeeded / failed, order approved / canceled / completed
- Order history, profile editing, avatar upload, password change
- Blog posts with tags and search, comments and replies, car reviews, testimonials

### Administrators (`/dashboard`)
- Revenue KPIs and charts (Chart.js), latest orders and payments
- Order management with status / date / text filters; status changes email the customer
- CRUD for cars (with image upload), categories, segments, pricing and discounts, locations, services, banners, testimonials, About and Contact pages
- Moderation of blogs, comments and reviews; contact message inbox; cart inspection
- User activation and role assignment (super admin only)

**Roles:** `ROLE_USER` → `ROLE_ADMIN` → `ROLE_SUPER_ADMIN` (hierarchical).

---

## Technology Stack

| Category | Technologies |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 3.5.8: Spring MVC, Spring Security, Spring Data JPA (Hibernate), Bean Validation, Spring Mail |
| Database | PostgreSQL, Flyway |
| Views | Thymeleaf, Thymeleaf Layout Dialect, Thymeleaf Spring Security extras |
| Frontend assets | Bootstrap 4, jQuery, SB Admin 2, Chart.js |
| Libraries | Lombok, ModelMapper, jsoup |
| Build & delivery | Maven, Docker (multi-stage `Dockerfile`), GitHub Actions |
| Testing | JUnit 5, Mockito, AssertJ, Spring Boot Test, Spring Security Test, Testcontainers |

---

## Architecture

A **layered monolithic Spring MVC application**: controllers handle requests and render Thymeleaf views,
services contain the business logic, and Spring Data JPA repositories access PostgreSQL.

```mermaid
flowchart LR
    Browser --> Security["Spring Security<br/>form login · CSRF · roles"]
    Security --> Web["controller/web<br/>public & customer pages"]
    Security --> Dash["controller/dashboard<br/>admin panel"]
    Security --> Api["JSON endpoints<br/>availability · payment status"]
    Web & Dash & Api --> Services["services"]
    Services --> Repos["Spring Data JPA"] --> DB[(PostgreSQL + Flyway)]
    Services --> Storage["File storage<br/>/uploads/**"]
    Services --> Mail["Email (SMTP, async delivery)"]
```

**Order lifecycle**

```
Cart (price snapshot) → Checkout → Order PENDING → Payment PROCESSING
    → SUCCEEDED → Order PAID → (admin) APPROVED / CANCELED / COMPLETED
    → FAILED    → Order PAYMENT_FAILED (the customer can pay again)
```

Prices are copied into cart and order items at the time of booking, so later price changes do not alter existing orders.

---

## Booking Consistency and Concurrency

- **No double booking:** checkout locks the involved car rows (`PESSIMISTIC_WRITE`, always in ascending id order
  to avoid deadlocks) and re-checks overlapping active orders inside the same `READ COMMITTED` transaction.
  Car-blocking statuses: `PENDING`, `PAID`, `PAYMENT_FAILED`, `APPROVED`.
- Re-activating a canceled or completed order (admin) goes through the same lock and re-check.
- **Payment finalization** obtains the provider result outside any transaction, then applies it in a short
  transaction that locks the **order row**, the same lock used by admin status changes. A payment result is applied
  only to `PENDING` / `PAYMENT_FAILED` orders; otherwise the payment is marked `CANCELED`.
- Cart creation and "add to cart" are safe against double clicks and parallel tabs.
- Emails are rendered during the request and delivered asynchronously; OTP emails stay synchronous so the user
  sees delivery errors.

These guarantees are covered by integration tests against a real PostgreSQL database (see [Testing](#testing)).

---

## Security

- BCrypt password hashing; password policy: at least 8 characters including a letter and a digit
- CSRF protection enabled; logout is `POST /cixis`
- Login brute-force protection: 5 failed attempts per email (or 20 per IP) within 15 minutes block further attempts for that period
- Rate limits on registration OTP (per IP and per email), password reset (per IP) and the contact form (per IP)
- Changing the account email requires the current password, and the previous address is notified
- Uploads limited to `jpg`, `jpeg`, `png`, `webp`, with size limits and random file names
- Redirect targets taken from requests are restricted to in-app paths (no open redirects)
- Admin-entered "About" HTML is sanitized with jsoup
- Ownership checks on orders, payments, cart items and blog posts
- Credentials are not stored in the repository; they are provided through environment variables

> Rate limits and login-attempt counters are kept **in memory per application instance**.

---

## Database

The PostgreSQL schema is managed by **Flyway** (`src/main/resources/db/migration`); Hibernate only validates it
(`spring.jpa.hibernate.ddl-auto=validate`).

| Migration | Content |
|---|---|
| `V1__baseline_schema.sql` | Full schema: 24 entity tables + 2 join tables |
| `V2__seed_roles.sql` | `ROLE_USER`, `ROLE_ADMIN`, `ROLE_SUPER_ADMIN` |

Databases created earlier by Hibernate are baselined at V1 automatically (`spring.flyway.baseline-on-migrate=true`).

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

## Project Structure

```
src/main/java/com/example/demo
├── config/        # Security configuration, web config, startup runners
├── security/      # UserDetailsService, login-attempt protection, rate limiter
├── controller/    # web/ (public + customer), dashboard/ (admin), api/
├── services/      # service interfaces, impl/, admin/, storage/
├── repository/    # Spring Data JPA repositories (incl. locking queries)
├── model/         # JPA entities and enums
├── dto/           # form and view DTOs
├── exception/     # CarUnavailableException
└── util/          # AfterCommit, SafeRedirect, HtmlSanitizer, SlugUtil
src/main/resources
├── db/migration/  # Flyway migrations
├── templates/     # Thymeleaf views (public, auth, dashboard, payment, mail, error)
└── static/        # CSS, JS, fonts, images
src/test/java      # unit tests and PostgreSQL integration tests
```

---

## Configuration

No credentials are stored in the repository. `application.properties` contains placeholders; real values come from
environment variables, a local `.env` file (used by `docker compose`) or an untracked `application-local.properties`
in the project directory. Start from [`.env.example`](.env.example).

| Environment variable | Purpose |
|---|---|
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | PostgreSQL connection |
| `POSTGRES_PASSWORD` | Password of the PostgreSQL container in `compose.yaml` |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | SMTP server (default `smtp.gmail.com:587`) |
| `APP_MAIL_FROM`, `APP_MAIL_ADMIN` | Sender address; recipient of admin notifications and contact messages |
| `APP_BASE_URL` | Base URL used in email links (default `http://localhost:8080`) |
| `APP_UPLOAD_DIR` | Directory for uploaded images (default `./uploads`) |
| `APP_BOOTSTRAP_SUPER_ADMIN_EMAIL` | Optional: a registered account that receives admin roles on startup |

Registration requires a working SMTP server, because accounts are created only after OTP verification.

---

## Getting Started

**Prerequisites:** JDK 17+, Maven, PostgreSQL (or Docker for `compose.yaml`), an SMTP account.

1. Copy `.env.example` and fill in your values (or set them as environment variables / in `application-local.properties`).
2. Start the application:
   ```bash
   mvn spring-boot:run
   ```
3. Open <http://localhost:8080>. Flyway creates the schema and the roles on the first start.
4. **First administrator:** register through the UI, then restart once with `APP_BOOTSTRAP_SUPER_ADMIN_EMAIL=<your email>`.

**Docker image** (multi-stage Maven build, Java 17 JRE runtime, non-root user):
```bash
docker build -t carbook .
```

**Simulated payment:** any 13–19 digit card number, expiry `MM/YY` and a 3–4 digit CVC are accepted;
the card `4000 0000 0000 0002` is declined.

---

## Testing

```bash
mvn test
```

The suite contains **130 automated tests** (unit tests with Mockito and integration tests with Spring Boot Test).
Integration tests run against a **real PostgreSQL** database:

- with Docker available, **Testcontainers** starts `postgres:16-alpine` automatically;
- without Docker, set `CARBOOK_IT_DB_URL`, `CARBOOK_IT_DB_USERNAME` and `CARBOOK_IT_DB_PASSWORD` to a disposable database;
- if neither is available, the integration tests are skipped.

Covered areas include concurrent checkouts and deadlock-free locking, payment finalization versus admin cancellation,
CSRF, login lockout, rate limits, upload validation, open redirects, HTML sanitizing, safe deletes, error pages,
Flyway migrations, and N+1 regression checks (the number of SQL statements must not grow with the number of rows).

A GitHub Actions workflow (`.github/workflows/ci.yml`) runs `mvn verify` and builds the Docker image on every push
and pull request.

---

## Known Limitations

- Payments are simulated: there is no real payment provider, refund or webhook handling.
- Unpaid `PENDING` orders keep their cars reserved until they are canceled (no automatic expiry).
- Rate limiting and login-attempt tracking are in memory (single instance).
- Open-session-in-view is enabled (Spring Boot default).
- There is no REST API documentation (Swagger/OpenAPI), because the application is server-rendered.
- No license file has been added yet.
