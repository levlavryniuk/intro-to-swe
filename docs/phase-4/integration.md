# Phase IV: integration with other modules (text for the final report)

Ready to paste into the Phase IV report. Sections: what was integrated, what belongs to other teams,
testing report rows, class diagram additions, and notes for the conclusions.

## 1. Integration with other modules

The project overview says modules "integrate via REST APIs and a shared authentication layer", and
Phase I FR-10 says accepted applicants are passed to the SIS (Team 5) and that sign-in and email connect
to the Core Platform (Team 2). In Phase IV, Admissions was connected to both modules and tested
end to end against their real code, running on one machine with MySQL 8:

| Connection | Other module | Direction | Endpoint |
|---|---|---|---|
| Sign-in through the platform (SSO) | Core Platform, Team 2 | Core → Admissions | our `GET /sso?sso_ticket=…`; their `POST /api/v1/auth/module-exchange` and `POST /api/v1/auth/introspect` |
| Decision emails as platform notifications | Core Platform, Team 2 | Admissions → Core | their `POST /api/v1/notifications` |
| Pipeline numbers in the platform report | Core Platform, Team 2 | Core → Admissions | our `GET /api/integration/reports` |
| Health monitoring | Core Platform, Team 2 | Core → Admissions | our `GET /api/integration/health` |
| Accepted applicant becomes a student (UC-15) | SIS, Team 5 | Admissions → SIS | `POST /api/sis/students` (see 2) |

How sign-in works: a person signs in on the Core Platform and opens the Admissions tile. The platform
sends them to our `/sso` with a one-use ticket that is valid for 60 seconds. Our server exchanges the
ticket for a token bound to Admissions, using a secret module key that never reaches the browser. It
then asks the platform who the token belongs to, and signs the person in as an applicant or as staff.
The local sign-in from Phases II–III stays for running the module on its own.

Design: the Phase II class diagram already isolated both modules behind interfaces (`MailGateway`,
`SisGateway`), so connecting them meant adding new implementations rather than changing the domain
classes. Both connections are switched off by default (stub SIS, no Core URL).

## 2. Functionality that belongs to other teams

Two pieces needed for the integration were missing on the other teams' side. Both teams were busy, so
**Team 4 wrote them, but they are part of Team 2's and Team 5's functionality**. They are kept apart
from our code, in `integration-kits/` in our repository, and were applied only to local copies for
testing. Nothing was pushed to the other teams' repositories.

- **Team 5 (SIS): creating a student record.** The SIS owns student data, and the project overview says
  Admissions "converts accepted applicants into student records in the SIS". Team 5's SIS, however, can
  only read students; its students are fixed demo data. We wrote `POST /api/sis/students`
  (`integration-kits/team5-sis/StudentIntakeController.java`) against their own `Student` model.
  Still to do for Team 5: an email field on `Student`.
- **Team 2 (Core Platform): name and email of the signed-in person.** Their introspection returns only the
  user id, role and permissions, and a module token may not call `/me`. We wrote a one-line change that adds
  `email` and `name` (`integration-kits/team2-core/introspect-email-and-name.patch`). Without it,
  Admissions still works but shows "Core Platform user <id>" with a placeholder email.

Everything else came from Team 2's existing code. That includes the `admissions` module entry, the
`modules.admissions` permission for Staff and Applicants, the ticket exchange, module notifications,
monitoring and the report fan-out. They only need configuration: `ADMISSIONS_MODULE_KEY`,
`ADMISSIONS_MODULE_URL`, `ADMISSIONS_MODULE_WEB_URL`.

## 3. Testing report rows (integration)

Format from the Phase IV template. Automated tests are in `CorePlatformIntegrationTest` and
`HttpSisGatewayTest`. The end-to-end run used `integration-kits/e2e_check.py` against the real Team 2
and Team 5 services on 11/28/26.

| Test case | Testing scenario | System output | Passed (Yes/No) |
|---|---|---|---|
| TC-I.1 | The Core Platform checks Admissions health without signing in | 200 `{"status":"UP","module":"admissions"}` | Yes |
| TC-I.2 | Report request with no token, an inactive token, an applicant token, an administrator token, and a faculty report | 401, 401, 403, 200 with the pipeline rows, and 200 with no rows | Yes |
| TC-I.3 | An applicant opens Admissions from the Core Platform | Redirected to `/applicant` and signed in as an applicant, linked to the Core user id | Yes |
| TC-I.4 | Staff open Admissions from the Core Platform twice | Redirected to `/staff` with the name and email from the platform; one user, no duplicate | Yes |
| TC-I.5 | Used or invalid ticket, missing ticket, or a person without Admissions access | Sent to `/login?sso=failed` or `/login?sso=denied` with a message | Yes |
| TC-I.6 | A local staff account with the same email opens Admissions from the platform as Core staff | The existing account is linked, not duplicated | Yes |
| TC-I.7 | A decision is recorded for a Core applicant and for a local applicant | Core applicant: platform notification (in-app + email), not the mail gateway. Local applicant: mail gateway | Yes |
| TC-I.8 | An applicant is accepted while the SIS is running | The SIS gets `ADM-<id>`, name, email and program; transfer done | Yes |
| TC-I.9 | The SIS already has the student (repeated transfer) | Counted as done; no second student | Yes |
| TC-I.10 | The SIS answers with an error or is not running | The transfer stays pending; the existing warning and Retry button apply (TC-15.2, TC-15.4) | Yes |
| TC-I.11 | A Core role other than Applicant, Staff or Administrator, or no role | `/login?sso=denied`; Administrator is signed in as staff | Yes |
| TC-I.12 | The platform's reply has no valid user id (`sub`) | `/login?sso=failed`; reports answer 502 | Yes |
| TC-I.13 | A person's Core role changed after their first sign-in (applicant ↔ staff) | `/login?sso=denied` in both directions | Yes |
| TC-I.14 | A Core applicant has the email of a local staff account | `/login?sso=denied`; the staff account is not linked | Yes |
| TC-I.15 | A local applicant account has the same email as the Core user | Not linked: `/login?sso=exists` for a Core applicant, `/login?sso=denied` for Core staff | Yes |
| TC-I.16 | Another Core user has the email of an account already linked to someone | `/login?sso=denied`; the existing link is kept | Yes |
| TC-I.17 | The platform sends a name over 200 characters or an email over 254 | The name is cut to 200; the long email is replaced by the placeholder | Yes |
| TC-I.18 | The new account cannot be saved (email already taken) | `/login?sso=failed`, not an error page | Yes |
| TC-I.19 | Local sign-up with an `@core-platform.invalid` email | 409 with a message; no account | Yes |
| TC-I.20 | The platform answers 500 or not-JSON to the ticket exchange or the token check | `/login?sso=failed`; reports answer 502 | Yes |
| TC-I.21 | Report request with a Basic header, an empty Bearer token, or a token over 4096 characters | 401, without calling the platform | Yes |
| TC-I.22 | Sign-in through the platform | New session id; the old XSRF-TOKEN cookie is replaced | Yes |
| TC-I.23 | The platform is not configured | `/sso` → `/login?sso=failed`; reports answer 503; health still answers UP | Yes |
| TC-I.24 | Mapping of Core roles (unit test) | Only Applicant, Staff and Administrator map to a local role | Yes |
| TC-I.25 | User id from the platform (unit test) | Only a positive whole number, as a number or as text, is accepted | Yes |
| TC-I.26 | A long error from the platform (unit test) | The message keeps the status and path, with a short one-line detail | Yes |
| TC-I.27 | `app.core.url` or `app.sis.url` is not an http(s) address | The module does not start and says which setting is wrong | Yes |
| TC-I.28 | The SIS already has a different person under `ADM-<id>` (e.g. after the Admissions database was reset) | Different email, or different name when the reply has no email: the transfer stays pending with Retry | Yes |
| E2E-1 | Real services: applicant signs in on the Core Platform, opens Admissions and applies | Signed in as "Alex Morgan" (applicant); application submitted (201) | Yes |
| E2E-2 | Real services: staff sign in on the Core Platform, open Admissions and accept the application | Status Accepted; decision sent through the platform; SIS transfer done | Yes |
| E2E-3 | Real services: check the other modules afterwards | SIS has student `ADM-4`; the applicant's platform inbox has the decision; the platform report lists Admissions rows; the platform gateway reaches `/health` | Yes |

TC-I.11 to TC-I.28 were added after the security review (section 3a). They are in
`CorePlatformIntegrationTest`, `CoreNotConfiguredTest`, `CorePlatformClientTest` and `HttpSisGatewayTest`.

## 3a. Security review and testing report rows (Phase IV)

Before the final release we reviewed all of our code for weak spots: access control (NFR-01), CSRF, document
upload, input checks and error messages (NFR-06), the new platform integration, the React front end and the
settings. Every finding was checked against the code, fixed, covered by a test, and the fixes were checked
again by a second reviewer.

What was found and fixed:

| Severity | Finding | Fix |
|---|---|---|
| High | Sign-in through the platform made every Core role except "Applicant" into Admissions staff (e.g. a future "Student" role) | Only Applicant, Staff and Administrator are let in; others get `sso=denied` |
| High | The first platform sign-in linked any local account with the same email. Local sign-up does not check the email, so someone could register a future applicant's email and later read their application; a Core applicant with a staff email became staff | Only local staff accounts are linked by email, and only to Core staff. A local applicant account gives `sso=exists`; other mixes give `sso=denied`. A changed Core role is refused |
| High | A long mail or platform error text did not fit the `failureReason` column, so the whole staff decision was rolled back | The text is put on one line and cut to 255 characters |
| Medium | A reply without a user id made all such people share one account (`core-0`) | The user id must be a positive number |
| Medium | Two changes to one application at the same time: the later one silently overwrote the status | Optimistic locking (`@Version`); the second change gets 409 "Someone else changed this application…" |
| Medium | Forms allowed longer text than the database holds (address, event location and link, file name, email) | Columns and limits now match; long file names are cut, keeping `.pdf` |
| Medium | After an Admissions database reset, the SIS could answer "already exists" for a different person and the new student was never sent | The reply's email (or name) must match, otherwise the transfer stays pending |
| Medium | Double clicks sent group emails and decisions twice | Buttons are disabled while sending (front end) |
| Low | Passwords over 72 bytes gave a 500 error; Cyrillic file names were lost on download; a missing file gave 500; the applicant page showed raw mail-server errors; event links accepted `javascript:`; lower-casing depended on the server's language | 400 with a message; UTF-8 file names; 404 with a message; a separate applicant view; only http(s) links; `Locale.ROOT` |
| Low | Platform sign-in did not renew the CSRF token; very long tokens were sent on to the platform; long upstream errors and emails went into the logs | Token renewed; tokens over 4096 characters refused; logs keep ids and short texts only |
| Low | Front end: failed loads looked like empty lists, an expired session was not noticed, a failed sign-out looked like success | Error messages; a 401 sends the user to sign in; sign-out failures are shown |

Known limitations we accepted (time, or a decision for the business owner):

- `sso=exists`: if someone else registered a person's email locally first, that person cannot use platform
  sign-in until staff sort it out (no email verification in Phase I scope).
- No limit on sign-in attempts, and sign-up says when an email already has an account.
- Staff can change a decision after the SIS transfer; the SIS is not told (business rule, not in UC-15).
- Anyone can opt a lead back in by sending a new inquiry with the same email ("latest choice wins", UC-11).
- The platform notification and the SIS call run inside the decision's database transaction.
- `/sso` cannot tell whether the person started the sign-in themselves (the ticket is one-use and valid 60 s).
- Plain http to the platform and the SIS is allowed, for the local demo.
- The demo accounts are on by default in the H2 quick start (off with MySQL).

Testing report rows (security). Tests are in `SecurityApiTest`, `RealCsrfCookieTest`, `ApiExceptionHandlerTest`,
`SignInTest`, `ApplicantApiTest`, `StaffApplicationApiTest`, `StaffOutreachApiTest`, `VisitorApiTest` and `DomainTest`.

| Test case | Testing scenario | System output | Passed (Yes/No) |
|---|---|---|---|
| TC-S.1 | A signed-in applicant (with a valid CSRF token) calls each of the 10 staff actions | 403 each; nothing changes, no email, no SIS call | Yes |
| TC-S.2 | A visitor calls the same 10 staff actions | 401 each; nothing changes | Yes |
| TC-S.3 | Applicants open the staff view of an application, including their own | 403; no personal data in the answer | Yes |
| TC-S.4 | Staff decision without a CSRF token, or with a wrong one | 403; status unchanged, no email | Yes |
| TC-S.5 | The real XSRF-TOKEN cookie sent back as the X-XSRF-TOKEN header | Accepted; wrong or missing cookie or header gives 403 | Yes |
| TC-S.6 | Application submitted (with files) without a CSRF token, or with a wrong one | 403; no application saved | Yes |
| TC-S.7 | Real sign-in with the cookie token, then a staff action | Signed in; a new token is issued; the action works only with the new token | Yes |
| TC-S.8 | Sign-out without a CSRF token | 403; still signed in | Yes |
| TC-S.9 | Sign-in without a CSRF token | 403 | Yes |
| TC-S.10 | Sign-up with an existing email in other letter case | 409 "An account with this email address already exists." | Yes |
| TC-S.11 | Sign-up with a 7-character password | 400 "Use at least 8 characters." | Yes |
| TC-S.12 | Sign-in with an unknown email | The same message as for a wrong password | Yes |
| TC-S.13 | Sign-up with an 80-character password; with exactly 72 | 400 "Use at most 72 characters."; 72 works | Yes |
| TC-S.14 | Sign-up with 30 and with 40 Cyrillic letters (60 and 80 bytes) | 30 works and can sign in; 40 gives 400, no account | Yes |
| TC-S.15 | Sign-up with an email over 254 characters | 400 "Use at most 254 characters." | Yes |
| TC-S.16 | A request larger than the upload limit | 413 "Each file must be a PDF of at most 15 MB." | Yes |
| TC-S.17 | A conflicting change reaches the error handler | 409 "Someone else changed this application at the same time. Reload and try again." | Yes |
| TC-A.5 (API) | Two applicants open their application page; a third has none | Each sees only their own; the third gets 404 | Yes |
| TC-1.7, TC-2.7 | Inquiry or event registration with an email over 254 characters | 400 with the field message | Yes |
| TC-3.9 | Address of 300 characters; of 301 | Saved in full; 400 | Yes |
| TC-3.10 | A PDF of exactly 15 MB | Accepted | Yes |
| TC-3.11 | An empty (0-byte) transcript | Refused with a message; nothing saved | Yes |
| TC-3.12 | File names with folders (`..\..\evil.pdf`, `/etc/x.pdf`) | Stored as `evil.pdf`, `x.pdf`; random names on disk | Yes |
| TC-3.13 | A file name of 300 characters | Stored as 255 characters ending in `.pdf` | Yes |
| TC-6.4 | The decision email failed; the applicant opens their status page | No mail-server error text is shown to the applicant (staff still see it) | Yes |
| TC-8.6 | Staff download a document with a Cyrillic name, or with quotes and line breaks | The name survives (`filename*=UTF-8''…`); one clean header | Yes |
| TC-8.7 | The stored file of a document is missing | 404 with a message; other documents still open | Yes |
| TC-8.8 | Bad application id, status filter or document type in the address | 400 with a plain message; unknown id gives 404 | Yes |
| TC-9.8 | Recording a decision when the mail error is 2000 characters long | Decision saved; email marked failed with a shortened reason | Yes |
| TC-9.9 | Saving an out-of-date copy of an application | Refused; the newer status and address stay | Yes |
| TC-9.10 | Status "BOGUS", Withdrawn or Submitted set by staff, broken JSON | 400, 409, 400 with plain messages; nothing logged or sent | Yes |
| TC-9.11 | Decision on a withdrawn application | 409 "The application was withdrawn and is closed."; no email, no SIS call | Yes |
| TC-9.12 | Someone else saves the application while a staff request is running | 409 with the message, not 500; the other change is kept | Yes |
| TC-10.7 | Group email where one recipient's mail error is 3000 characters | Sent 1, failed 1; the reason is shortened; the other email is recorded | Yes |
| TC-12.6 | Event location of 300 characters and a 450-character link; location of 301 | Saved; 400 | Yes |
| TC-12.7 | Event link `javascript:alert(1)`, `ftp://…`, no scheme, or with a space | 400 "Enter a link that starts with http:// or https://."; empty link is fine | Yes |

All 152 automated tests pass: the 85 from Phase III, 10 integration tests (TC-I.1–TC-I.10), and 57 added in
the security review.

## 4. Final class diagram: what to add

New classes since the Phase II/III diagram (draw them in Astah; the course does not accept generated diagrams):

| Class | Package | Relationship |
|---|---|---|
| `HttpSisGateway` | integration | realizes `SisGateway` (beside `StubSisGateway`) |
| `CorePlatformClient` | integration | used by `CoreNotificationGateway`, `CoreSignInController`, `CoreIntegrationController` |
| `CorePlatformClient.CoreIdentity` (record) | integration | returned by `CorePlatformClient.introspect` |
| `CoreNotificationGateway` | integration | used by `EmailService`; sends an `EmailMessage` for an `Applicant` whose `platformUserId` is `core-<id>` |
| `CoreSignInController` | security | uses `CorePlatformClient` and `AccountService.signInFromCore` |
| `CoreIntegrationController` | web | uses `PipelineService` (`PipelineReport`) and `CorePlatformClient` |

| `ServiceUrls` | integration | used by `CorePlatformClient` and `HttpSisGateway` (checks the URLs, shortens upstream texts) |
| `AccountService.CoreSignInRefused` (exception) | security | thrown by `AccountService.signInFromCore`, handled by `CoreSignInController` |
| `ApplicantEmailView` (record) | web.dto | the applicant's view of a decision email, without the failure reason |

Changed: `AccountService.signInFromCore(coreUserId, staff, email, name)`, `UserRepository.findByPlatformUserId`,
and `EmailService` now depends on `CoreNotificationGateway` as well as `MailGateway`.
`User.platformUserId` now holds `core-<id>` for platform users (it was `local-<id>` only).
`Application` has a new `version` attribute (optimistic locking).

## 5. Notes for the conclusions

- **What worked:** the gateway interfaces from the Phase II design. The SIS and mail connections were new
  implementations of existing interfaces, so no domain class changed.
- **What did not:** cross-team agreement. No shared API contract was agreed early. Team 5's SIS never got an
  endpoint for new students, and Team 2's introspection omits the person's identity. We found both only when
  integrating in the last week. Both teams' services also use MySQL, and Team 5's uses the same port (8080)
  as ours.
- **Recommendation for future groups:** agree the integration contracts (endpoints, JSON fields, who owns
  which step) in Phase II, and test them against each other's running code before Phase IV.
- **Integration issues found in Phase IV:** 2 missing pieces on other teams' side (above) and 1 port conflict.
  No defects were found in Admissions during integration testing.
- **Security review:** a code review before the release found 3 High, 5 Medium and several Low problems
  in Admissions (section 3a), mostly in the new platform sign-in and in edge cases of input length. All
  were fixed and tested except the accepted limitations listed there. Lesson: integration code needs the
  same review as the core code, and tests should include "wrong" partners (unknown roles, broken replies).
- **Seen in Team 5's kit (`integration-kits/team5-sis`, their functionality):** the student endpoint has no
  authentication and allows any web origin, and a repeated id returns the existing student's full record.
  Team 5 should add a shared key and return only the id.
