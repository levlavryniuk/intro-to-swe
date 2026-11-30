# Integration kits: code that belongs to other teams

Admissions (Team 4) connects to two other modules of the AUK platform (Phase I, FR-10):

| Module | Team | Repository | What Admissions uses |
|---|---|---|---|
| Core Platform & Admin | Team 2 | [mikhail2574/sdt-213-final](https://github.com/mikhail2574/sdt-213-final) | sign-in (SSO ticket, introspection), notifications, health monitoring, reports |
| Student Registration & Records (SIS) | Team 5 | [DmitriyIlnytskiy/sdt213_group_project](https://github.com/DmitriyIlnytskiy/sdt213_group_project) | creating a student record for each accepted applicant (UC-15) |

Our side of both connections is in `src/main` (see "Integration with other modules" in the main README).
Each connection also needs something **on the other team's side that was not there**. Both teams were
too busy to add it before Phase IV, so we wrote it ourselves and keep it here.

> **This folder is not part of the Admissions module.** Its contents are functionality of Team 2 and
> Team 5. They are offered to those teams to add to their own repositories. We never pushed anything to
> their repositories; for our demo we apply the kits to local copies.

## `team5-sis/StudentIntakeController.java` — Team 5 functionality

**Missing on Team 5's side:** an endpoint that creates a student. Their SIS (last change 10/20/26) can
only *read* students (`GET /api/sis/student/{id}`); its students are hard-coded demo data. The project
overview makes this the SIS's job: Admissions "converts accepted applicants into student records in the
SIS", and the SIS "owns core student data".

**What we wrote for them:** `POST /api/sis/students` in their package, using their existing `Student`
model and `StudentRepository`.

```http
POST /api/sis/students
Content-Type: application/json

{"id":"ADM-4","name":"Alex Morgan","email":"applicant@coreplatform.dev","program":"Business Administration","admissionStatus":"ACCEPTED"}
```

`201 Created` (new student) · `200 OK` (student already exists, so a retried transfer is harmless) ·
`400` (id, name or program missing). Their `Student` has no email field, so the email is not stored yet;
adding it is left to Team 5.

**To use it:** copy the file to `sis/src/main/java/com/university/sis/controller/` in their project.

## `team2-core/introspect-email-and-name.patch` — Team 2 functionality

**Missing on Team 2's side:** the name and email of the person in the introspection reply.
`POST /api/v1/auth/introspect` returns only the Core user id, role and permissions, and the token bound
to a module may not call `/api/v1/me`. A module therefore cannot tell who signed in.

**What we wrote for them:** a one-line change to `IntegrationApi.introspect` that adds `email` and
`name` to the reply.

**Without the patch** Admissions still works: a person who comes from the Core Platform is known as
"Core Platform user &lt;id&gt;" with a placeholder email, and decision emails still reach them as Core
notifications (they are addressed by Core user id).

**To use it:** `git apply introspect-email-and-name.patch` in the root of their repository.

Everything else Admissions needs from Team 2 already exists in their code: the `admissions` module,
the `modules.admissions` permission for Staff and Applicants, the SSO ticket exchange, introspection,
module notifications, health monitoring and the report fan-out. They only need configuration (below).

## Running all three modules together

Tested on 11/28/26 with JDK 17 and one MySQL 8 server (any port; 3307 below).

1. **Databases.** Create `core_platform` (user `core_platform` / `core_dev_password`, Team 2's default)
   and `university_sis`.
2. **Team 5 SIS, port 8081** (with the kit copied in):

   ```bash
   cd sis && ./mvnw -DskipTests package
   java -jar target/sis-0.0.1-SNAPSHOT.jar --server.port=8081 \
     "--spring.datasource.url=jdbc:mysql://127.0.0.1:3307/university_sis?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC" \
     --spring.datasource.username=root --spring.datasource.password=
   ```

3. **Team 2 Core Platform, port 8000** (with the patch applied). Pick a long random key and give the
   same value to both modules:

   ```bash
   cd Core_Platform_Admin_App/backend && mvn -DskipTests package
   ADMISSIONS_MODULE_KEY=<key> \
   ADMISSIONS_MODULE_URL=http://127.0.0.1:8080/api/integration \
   ADMISSIONS_MODULE_WEB_URL=http://localhost:8080/sso \
   DATABASE_URL=jdbc:mysql://127.0.0.1:3307/core_platform SEED_DEMO=1 \
   java -jar target/core-api-1.0.0.jar
   ```

   Their React portal (`Core_Platform_Admin_App/frontend`, `npm install && npm run dev`, port 5173)
   shows an Admissions tile that opens our module.
4. **Admissions, port 8080**, on MySQL too (the `admissions` database is created on first start):

   ```bash
   ./mvnw -DskipTests package
   CORE_URL=http://127.0.0.1:8000 CORE_MODULE_KEY=<key> \
   SIS_MODE=http SIS_URL=http://127.0.0.1:8081 \
   DB_PORT=3307 DB_USER=root DB_PASSWORD= DEMO_DATA=true \
   java -jar target/admissions-0.1.0-SNAPSHOT.jar --spring.profiles.active=mysql
   ```

   Do not use the in-memory database here. The SIS student id is `ADM-<application id>`, and the in-memory
   database starts the ids again after every restart while the SIS keeps its students: a new applicant would
   get an id the SIS already has, and the transfer would stay pending. If Admissions ever ran in memory
   against this SIS, empty `university_sis` before the demo.

5. **Check:** `python e2e_check.py` signs in on the Core Platform with Team 2's seeded demo accounts,
   opens Admissions through SSO, applies, accepts the application as staff, and checks the Core inbox,
   the SIS student, the Core report and the health check. All 14 checks passed on 11/28/26.
