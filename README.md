# Student ID Benefits Management System (Java + PostgreSQL)

Full-stack web application with **HTML5/CSS3/JavaScript frontend** + **native Java backend** (`HttpServer`, no Maven/Spring needed) + **PostgreSQL database**.

The PostgreSQL JDBC driver is pre-included in `lib/`.

---

## What you need
1. **Java JDK 11 or newer** (e.g. Adoptium Eclipse Temurin or Oracle JDK) – must include `javac` and `java` in PATH.
2. **PostgreSQL** running locally or in cloud (remember your `postgres` superuser password).

---

## Quick Start (3 steps)

1. Open `config.properties` and verify `db.password` matches your PostgreSQL password (defaults to `postgres`).
2. Run the application:
   - **Windows**: Double-click **`run.bat`** (or open command prompt and run `run.bat`).
   - **Linux / macOS**: `./run.sh`
3. Open **http://localhost:8080** in your web browser.

> On the first startup, the application **automatically creates the database `student_benefits_db`, all required tables, constraints, and initial sample data**. No manual SQL scripts are required!

---

## Default Accounts & Logins

| Role | Portal Login ID | Password | Email |
|---|---|---|---|
| **Student** | `student` | `123` | `student@example.com` |
| **Coordinator / Staff** | `admin` | `123` | `admin@university.edu` |

*New students can also self-register their Student ID at `http://localhost:8080/student-register.html`.*

---

## System Pages & Links

| Page | Description | Address |
|---|---|---|
| **Landing & Role Selector** | Portal homepage | http://localhost:8080/ |
| **Student Login** | Student authentication | http://localhost:8080/student-login.html |
| **Student Register** | Register new Student ID | http://localhost:8080/register *(or `/student-register.html`)* |
| **Forgot Password** | Reset student password | http://localhost:8080/forgot-password.html |
| **Student Dashboard** | Digital Student ID card, passes, savings | http://localhost:8080/student-dashboard.html |
| **Browse Perks Catalog** | Live searchable benefits & claims | http://localhost:8080/benefits.html |
| **Coordinator Console** | Administer perks, ID cards, redemptions | http://localhost:8080/admin-login.html |

---

## Key Features

- **Digital Student ID Card**:
  - Automatically rendered digital ID badge displaying student name, verified ID number, department/major, card expiry date, dynamic status badge (`ACTIVE`, `EXPIRED`, `SUSPENDED`), and simulated barcode.
- **Benefits & Perks Catalog**:
  - Live perks filtered across categories: **Dining**, **Transit**, **Health & Wellness**, **Technology**, **Academics**, and **Entertainment**.
  - One-click perk claiming generating verified unique alphanumeric voucher passes (`BEN-XXXX-STU`).
- **Student Dashboard**:
  - Real-time tracking of active claimed passes, total savings realized, and catalog perks.
  - Interactive digital pass modal with QR pass placeholder, voucher code, and terms.
  - Ability to cancel active unredeemed passes.
- **Coordinator & Administration Console**:
  - Real-time statistics: total perks in catalog, active student cards, total claims redeemed, and total student financial savings delivered.
  - **Quick Redemption Tool**: enter a student voucher code to verify and redeem it in seconds.
  - **Perks Inventory Management**: Add new perks, edit details, adjust discount values and estimated savings, and delete perks.
  - **Student ID Management**: View all enrolled students, search by ID or name, edit profiles, renew student ID cards for 1 year, and manage card statuses.
  - **Claims Audit Log**: Track all historical and active redemptions with timestamps and student details.
- **Enterprise Security**:
  - Passwords hashed using PBKDF2 with HMAC-SHA256 and unique cryptographic salt.
  - Rate-limited password recovery preventing brute-force attempts.
  - Role-based token authentication with automatic expiration.

---

## Project Structure

```
student-id-benefits-management-system/
├── config.properties      Database credentials, port, and SSL configuration
├── run.bat                Windows compile and launch script
├── run.sh                 Linux / macOS compile and launch script
├── lib/
│   └── postgresql.jar     PostgreSQL JDBC driver
├── src/sibms/
│   ├── Main.java          Server entry point, startup banner, and shutdown hooks
│   ├── Config.java        Configuration loader (properties & env variables)
│   ├── Db.java            Database pool, auto-DDL, and seed dataset
│   ├── Auth.java          PBKDF2 encryption and session management
│   ├── Json.java          Zero-dependency lightweight JSON parser & serializer
│   ├── StaticFiles.java   HTTP static file server with clean URL aliases
│   └── Api.java           Complete REST API endpoints for all operations
├── public/
│   ├── index.html         Landing page and role selector
│   ├── style.css          Design system (Slate & Emerald theme, cards, tables, badges)
│   ├── script.js          Frontend API client and reactive UI controllers
│   ├── student-login.html Student authentication page
│   ├── student-register.html New student registration
│   ├── forgot-password.html Password recovery
│   ├── student-dashboard.html Student ID card widget and claimed passes
│   ├── benefits.html      Perks catalog with category filter tabs
│   └── admin-dashboard.html Coordinator administration console
└── docs/
    ├── data-dictionary.md Detailed schema and column documentation
    ├── student-benefits-erd.puml PlantUML Entity-Relationship Diagram
    └── student-benefits-class.puml PlantUML Class Diagram
```

---

## REST API Overview

All API endpoints are hosted under `/api`, consume and produce JSON, and accept `Authorization: Bearer <token>`:

| Method & Route | Access | Description |
|---|---|---|
| `POST /api/login` | Public | Authenticates student or coordinator (`{role, username, password}`) |
| `POST /api/register` | Public | Self-registration for new students; returns active session token |
| `POST /api/forgot-password`| Public | Reset password using Student ID + registered email |
| `POST /api/logout` | Authenticated | Clears user session |
| `GET /api/me` | Authenticated | Returns current profile and student ID card status |
| `GET /api/benefits?q=&category=` | Authenticated / Public | Returns list of available perks |
| `POST /api/benefits` | Coordinator | Create a new perk / partner discount |
| `PUT /api/benefits/{id}` | Coordinator | Update perk details or toggle status |
| `DELETE /api/benefits/{id}` | Coordinator | Remove perk from catalog |
| `POST /api/benefits/{id}/claim` | Student | Claim a perk and generate unique voucher code |
| `GET /api/student/dashboard` | Student | Returns student ID card info, active passes, and savings stats |
| `POST /api/student/claims/{id}/cancel` | Student | Cancel an active unredeemed pass |
| `GET /api/admin/stats` | Coordinator | High-level metrics, savings totals, and system alerts |
| `GET /api/members?q=` | Coordinator | Search and view all registered students and card statuses |
| `POST /api/members` | Coordinator | Register a new student and issue active ID card |
| `PUT /api/members/{id}` | Coordinator | Update student profile or card status |
| `DELETE /api/members/{id}` | Coordinator | Remove student and cascade delete claim history |
| `POST /api/members/{id}/renew-card` | Coordinator | Renew student ID card for 1 full year |
| `GET /api/claims?q=&status=` | Coordinator | View all benefit claims and redemptions |
| `POST /api/claims/redeem` | Coordinator | Verify and mark voucher as redeemed (`{voucherCode}`) |
| `GET /api/health` | Public | Verifies PostgreSQL database connectivity |

---

## Troubleshooting

- **"password authentication failed for user postgres"**:
  Open `config.properties` and update `db.password` with your PostgreSQL password.
- **"Connection refused" / Database unreachable**:
  Verify your PostgreSQL service is running (`Get-Service *postgres*` on Windows).
- **"Port 8080 already in use"**:
  Change `server.port` in `config.properties` to an open port (e.g., `8085` or `9000`).
