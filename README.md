# Admissions, Recruitment & Outreach Platform (Team 4)

Team 4's module of the AUK university management platform: inquiries, event registration,
applications with documents, review and decisions, email to leads, and the pipeline overview.
Team: Bogdan Borachuk, Lev Lavryniuk, Antonii Maltsev.

This is the **Phase IV final version**: the Phase III implementation, connected to the Core Platform (Team 2)
and the SIS (Team 5) as described in "Integration with other modules" below. Built on the course's unified stack:

- **Front end:** JavaScript + React + HTML5 (React 18, Vite, React Router) in `frontend/`
- **Back end:** Java 17+ with Spring Boot 3 (REST API, Spring Security) in `src/`
- **Database:** MySQL 8 (H2 in memory for a quick start and for the automated tests)

## Repository layout

```
pom.xml, mvnw, mvnw.cmd   Maven build: builds the back end and the React front end together
frontend/                 React front end (see "Front end" below)
src/main/java/...         Spring Boot back end, a REST API (see "Code structure" below)
src/main/resources/       configuration
src/test/java/...         automated tests (JUnit 5)
integration-kits/         code that belongs to Team 2 and Team 5, written by us (see that folder's README)
docs/                     reports, team journals, time logs, meeting links
docs/phase-2/             Phase II: functional test plan
```

## Running it

You need **JDK 17 or newer**. The Maven wrapper does the rest: it also downloads Node.js and builds the
React front end, so you don't need Node installed just to run the app. It uses the JDK in `JAVA_HOME` if that is
set, otherwise `java` on your PATH, so check whichever one applies (an old Java 8 on PATH is a common
cause of "release version 17 not supported"). Tested with JDK 17, 24 and 25.

### With MySQL (the project's database)

1. Start MySQL 8 and make sure you know a user that can create a database.
2. Run (the `admissions` database is created on first start):

   ```bash
   DB_USER=root DB_PASSWORD=yourpassword ./mvnw spring-boot:run -Dspring-boot.run.profiles=mysql
   ```

   On Windows PowerShell:

   ```powershell
   $env:DB_USER="root"; $env:DB_PASSWORD="yourpassword"; .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=mysql"
   ```

   `DB_HOST`, `DB_PORT` and `DB_NAME` can be set the same way (defaults: `localhost`, `3306`, `admissions`).
   With MySQL the demo data and demo accounts are **not** loaded unless you also set `DEMO_DATA=true`.

   A MySQL database created before the Phase IV security fixes gets the new `version` column by itself, but
   Hibernate does not widen old columns. Run this once (or drop and recreate the database):
   `ALTER TABLE application MODIFY address VARCHAR(300); ALTER TABLE events MODIFY location VARCHAR(300), MODIFY online_link VARCHAR(500);`

### Quick start without MySQL

```bash
./mvnw spring-boot:run
```

This uses an in-memory H2 database, so all data is gone when the app stops. Handy for a quick demo.

Then open <http://localhost:8080>. The first build takes a few minutes because it downloads Node.js and the
npm packages; later builds are quick.

### Demo accounts

Demo data (programs, events, inquiries, three sample applications) is loaded on first start.
These are test values for the prototype only, set in `src/main/resources/application.properties`:

| Role | Email | Password |
|---|---|---|
| Admissions staff | `staff@auk.edu.ua` | `staff-demo-2026` |
| Applicant (no application yet) | `applicant@example.com` | `applicant-demo-2026` |

Anyone can also create a new applicant account on the site.

## Pages

| Page | Who | Use cases |
|---|---|---|
| `/` | Visitor | UC-1 Submit Inquiry, UC-2 Register for Event |
| `/signup` | Visitor | creates an applicant account (local sign-in) |
| `/login` | Applicant, staff | sign in with email address and password |
| `/applicant` | Applicant | UC-3 Submit, UC-4 Edit, UC-5 Withdraw, UC-6 Track Application Status |
| `/staff` | Staff | UC-7 to UC-14, and UC-15 runs when an applicant is accepted |

## Integration with other modules

FR-10 of Phase I: accepted applicants go to the SIS (Team 5); sign-in, email and reporting connect to the
Core Platform (Team 2). Both are switched off by default, so the module still runs on its own.

| Connection | Direction | How |
|---|---|---|
| Sign-in (SSO) | Core → Admissions | The Core portal's Admissions tile opens `/sso?sso_ticket=...`. We exchange the one-use ticket (`POST /api/v1/auth/module-exchange`), introspect the token (`POST /api/v1/auth/introspect`) and sign the person in as applicant or staff, creating or linking the local user by Core user id. Only the Core roles Applicant, Staff and Administrator are let in. A local staff account with the same email is linked on the first sign-in; a local applicant account is not (`/login?sso=exists`: sign in with the local password), and any other mismatch of role or account gives `/login?sso=denied`. |
| Decision emails | Admissions → Core | For applicants who came through the Core Platform, emails go to `POST /api/v1/notifications` (in-app and email). Leads and local accounts still use `MailGateway`. |
| Reports | Core → Admissions | `GET /api/integration/reports?period=...` returns the overview numbers as `{rows:[{metric,value}]}`, after checking the caller's Core token. |
| Health | Core → Admissions | `GET /api/integration/health` answers `{"status":"UP"}` for Core monitoring. |
| New students | Admissions → SIS | On Accepted (UC-15): `POST {SIS}/api/sis/students`. A transfer that fails stays pending and can be retried. |

Server-to-server calls to the Core Platform carry our module key (`X-Module-Key`); the key is never sent
to the browser. Settings: `app.core.url`, `app.core.module-key`, `app.sis.mode`, `app.sis.url` (below).

**Parts that belong to the other teams.** Two pieces this needs were missing on the other side. Team 5's SIS
has no endpoint to create a student, and Team 2's introspection does not return the person's name and
email. Both teams were too busy to add them, so we wrote them and keep them in
[`integration-kits/`](integration-kits/README.md), marked as Team 5 and Team 2 functionality, with the steps
to run all three modules together. We did not push anything to their repositories.

## Front end

A React single-page app in `frontend/`. It only talks to the back end through the REST API under `/api`.

| File | Contents |
|---|---|
| `src/App.jsx` | routes and the top bar |
| `src/api.js` | calls to the REST API (sends the CSRF token, returns the server's messages) |
| `src/auth.jsx` | who is signed in; `RequireRole` keeps staff and applicant pages apart |
| `src/components.jsx` | form fields with error messages, status badges, message boxes |
| `src/pages/` | `HomePage`, `SignUpPage`, `SignInPage`, `ApplicantPage`, `StaffPage` |
| `src/pages/staff/` | one component per staff tab: overview, inquiries, applications, email, events, programs |

To work on the front end with instant reload, run the back end (`./mvnw spring-boot:run`) and, in a second
terminal, the Vite dev server (needs Node.js 18+):

```bash
cd frontend
npm install
npm run dev
```

Open <http://localhost:5173>; API calls are passed on to the back end on port 8080.

## Code structure

The classes follow the Phase II class diagram (`docs/` report, section "Class Diagram").

| Package | Contents |
|---|---|
| `domain` | `User`, `Applicant`, `StaffMember`, `Lead`, `Inquiry`, `Program`, `Event`, `EventRegistration`, `Application`, `Document`, `StatusChange`, `EmailMessage`, `PipelineReport` and the enums. The rules live here, e.g. `Application.changeStatus` writes the decision log entry and `Program.isOpen` decides the deadline. |
| `repository` | Spring Data JPA repositories (MySQL / H2). |
| `service` | One service per group of use cases; they load data, call the domain methods and save. `DocumentStorage` checks uploads (PDF, at most 15 MB) and keeps files in a private folder. |
| `integration` | `MailGateway` and `SisGateway` from the class diagram. `HttpSisGateway` sends accepted applicants to Team 5's SIS (`StubSisGateway` stands in when it is not running). `CorePlatformClient` calls Team 2's Core Platform, and `CoreNotificationGateway` sends email to Core users as Core notifications. Other mail goes to the log or a test SMTP server (`app.mail.mode`). |
| `security` | Sign-in through the Core Platform (`CoreSignInController`, `/sso`) and the local sign-in for running the module on its own (Spring Security). Kept out of `domain` on purpose. |
| `web` | REST controllers (`/api/public`, `/api/applicant`, `/api/staff`) and request/response records. `SpaController` serves the React app for its page addresses. `CoreIntegrationController` (`/api/integration`) is what the Core Platform calls: health and reports. |

The operations the class diagram puts on `Applicant` and `StaffMember` (for example
`StaffMember.recordDecision`) are carried out by the services on behalf of the signed-in user.

## Tests

```bash
./mvnw test
```

153 tests: unit tests of the domain rules, sign-in tests, tests that start the whole module and call the REST API
the way the React app does, integration tests against a fake Core Platform and a fake SIS (`TC-I.x`), and
security tests from the Phase IV review (`TC-S.x`; see `docs/phase-4/integration.md`, section 3a). The 95 tests
before the security review also passed against a real MySQL 8 server; the new ones were run on H2 only. Each test name starts with the test case ID from the functional test plan
(`docs/phase-2/functional-test-plan.docx`), e.g. `TC-3.4 A file that is not a PDF is rejected`.

## Settings worth knowing

| Property | Default | Meaning |
|---|---|---|
| `app.storage.dir` | `./data/uploads` | where uploaded documents are kept (not served publicly) |
| `app.mail.mode` | `log` | `log` prints emails; `smtp` sends via `spring.mail.host` |
| `app.sis.mode` | `stub` | `http` sends accepted applicants to Team 5's SIS at `app.sis.url`; env `SIS_MODE` |
| `app.sis.url` | `http://127.0.0.1:8081` | Team 5's SIS; env `SIS_URL` |
| `app.sis.available` | `true` | stub only: set `false` to see the warning when the SIS cannot be reached |
| `app.core.url` | empty (off) | Team 2's Core Platform, e.g. `http://127.0.0.1:8000`; env `CORE_URL` |
| `app.core.module-key` | empty (off) | the value Team 2 sets as `ADMISSIONS_MODULE_KEY`; env `CORE_MODULE_KEY`, never committed |
| `app.demo-data` | `true` | load the demo data on first start |
