"""End-to-end check: Core Platform (8000) -> Admissions (8080) -> SIS (8081). Uses Core's seeded demo accounts."""
import json, urllib.request, urllib.error, http.cookiejar, uuid, sys

CORE, ADM, SIS = "http://127.0.0.1:8000/api/v1", "http://localhost:8080", "http://127.0.0.1:8081/api/sis"

def call(opener, method, url, body=None, headers=None, raw=None, ctype="application/json"):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    if data is not None and ctype: req.add_header("Content-Type", ctype)
    try:
        with opener.open(req, timeout=15) as r: return r.status, r.read().decode(), r.geturl()
    except urllib.error.HTTPError as e: return e.code, e.read().decode(), url

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k): return None

def core_login(email, password):
    s, b, _ = call(urllib.request.build_opener(), "POST", CORE + "/auth/login", {"email": email, "password": password})
    assert s == 200, (s, b); return json.loads(b)["access_token"]

def open_admissions(core_token):
    """Like clicking the Admissions tile in the Core portal: ticket -> launch URL -> our /sso."""
    s, b, _ = call(urllib.request.build_opener(), "POST", CORE + "/auth/module-ticket", {"code": "admissions"},
                   {"Authorization": "Bearer " + core_token})
    assert s == 200, (s, b); launch = json.loads(b)["launch_url"]
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar), NoRedirect)
    try: opener.open(launch, timeout=15); where = None
    except urllib.error.HTTPError as e: where = e.headers.get("Location")
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    call(opener, "GET", ADM + "/api/public/me")  # gets the XSRF-TOKEN cookie
    s, me, _ = call(opener, "GET", ADM + "/api/public/me")
    xsrf = next((c.value for c in jar if c.name == "XSRF-TOKEN"), "")
    return opener, xsrf, launch.split("?")[0], where, json.loads(me)

def multipart(fields, files):
    b = uuid.uuid4().hex; out = b""
    for k, v in fields.items():
        out += f"--{b}\r\nContent-Disposition: form-data; name=\"{k}\"\r\n\r\n{v}\r\n".encode()
    for k, (name, content) in files.items():
        out += f"--{b}\r\nContent-Disposition: form-data; name=\"{k}\"; filename=\"{name}\"\r\nContent-Type: application/pdf\r\n\r\n".encode() + content + b"\r\n"
    return out + f"--{b}--\r\n".encode(), "multipart/form-data; boundary=" + b

pdf = b"%PDF-1.4\n1 0 obj <</Type /Catalog>> endobj\ntrailer <</Root 1 0 R>>\n%%EOF\n"
ok = True
def check(label, cond, detail=""):
    global ok; ok &= bool(cond); print(("PASS " if cond else "FAIL ") + label + (f"  [{detail}]" if detail else ""))

# 1. Applicant opens Admissions from the Core portal
app_core = core_login("applicant@coreplatform.dev", "applicant123")
op, xsrf, launch_base, where, me = open_admissions(app_core)
check("Core launch URL points at our /sso", launch_base == "http://localhost:8080/sso", launch_base)
check("SSO redirects the applicant to /applicant", where and where.endswith("/applicant"), where)
check("Signed in here as the Core applicant (name from Core)", me.get("role") == "APPLICANT" and me.get("name") == "Alex Morgan", me)

s, b, _ = call(urllib.request.build_opener(), "GET", ADM + "/api/public/programs")
program = next(p for p in json.loads(b) if p["open"])
body, ctype = multipart({"programId": program["id"], "phone": "+380 67 123 4567", "address": "Kyiv, Ukraine",
                         "lastSchool": "Kyiv Lyceum No. 5", "graduationYear": "2026", "gradeAverage": "11.2"},
                        {"transcript": ("t.pdf", pdf), "proofOfIdentity": ("id.pdf", pdf), "motivationEssay": ("e.pdf", pdf)})
s, b, _ = call(op, "POST", ADM + "/api/applicant/application", raw=body, ctype=ctype, headers={"X-XSRF-TOKEN": xsrf})
check("Applicant submits an application", s == 201, s)
app_id = json.loads(b)["application"]["id"] if s == 201 else None

# 2. Staff open Admissions from the Core portal and accept the application
staff_core = core_login("staff@coreplatform.dev", "staff123")
sop, sxsrf, _, swhere, sme = open_admissions(staff_core)
check("SSO redirects staff to /staff", swhere and swhere.endswith("/staff"), swhere)
check("Signed in here as Core staff", sme.get("role") == "STAFF", sme)
s, b, _ = call(sop, "POST", f"{ADM}/api/staff/applications/{app_id}/status", {"status": "ACCEPTED", "condition": None},
               {"X-XSRF-TOKEN": sxsrf})
d = json.loads(b) if s == 200 else {}
check("Staff record Accepted", s == 200, s)
check("Decision sent (through Core)", d.get("email", {}).get("status") == "SENT", d.get("email"))
check("SIS transfer done, no warning", d.get("application", {}).get("sisTransferDone") is True and not d.get("sisWarning"), d.get("sisWarning"))

# 3. What the other modules now show
s, b, _ = call(urllib.request.build_opener(), "GET", f"{SIS}/student/ADM-{app_id}")
check("Team 5 SIS has the new student ADM-" + str(app_id), s == 200 and json.loads(b).get("name") == "Alex Morgan", b[:120])
s, b, _ = call(urllib.request.build_opener(), "GET", CORE + "/notifications?before=0&size=5", headers={"Authorization": "Bearer " + app_core})
items = json.loads(b).get("items", []) if s == 200 else []
check("Core inbox of the applicant has the decision", any(i.get("source") == "admissions" for i in items), [(i.get("source"), i.get("title")) for i in items][:3])
admin = core_login("admin@coreplatform.dev", "admin123")
s, b, _ = call(urllib.request.build_opener(), "GET", CORE + "/reports?period=Fall%202026", headers={"Authorization": "Bearer " + admin})
rep = json.loads(b) if s == 200 else {}
adm_rows = [r for r in rep.get("rows", []) if r.get("module") == "admissions"]
check("Core report includes Admissions rows", len(adm_rows) > 0, [(r["metric"], r["value"]) for r in adm_rows][:4])
check("Admissions not in missing_modules", all(m.get("module") != "admissions" for m in rep.get("missing_modules", [])), rep.get("missing_modules"))
s, b, _ = call(urllib.request.build_opener(), "GET", CORE + "/modules/admissions/health", headers={"Authorization": "Bearer " + admin})
check("Core gateway reaches Admissions /health", s == 200, b[:80])
print("ALL PASSED" if ok else "SOME CHECKS FAILED")
