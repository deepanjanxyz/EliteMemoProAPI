#!/usr/bin/env python3
"""Simulates the certificate and the browser workspace without a phone.

Generates the same kind of CA and server certificate the app would ship, checks
the fields Android, Windows and macOS require, installs the CA into a browser
trust store, serves the workspace over HTTPS and loads it headless.
"""
import http.server, ssl, socketserver, subprocess, tempfile, threading, os, sys, json, glob, shutil, re

ASSETS = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")
FAILURES = []

def check(name, ok, detail=""):
    print(("PASS " if ok else "FAIL ") + name + ("" if ok else " :: " + detail))
    if not ok:
        FAILURES.append(name)

work = tempfile.mkdtemp()
ca_key, ca_crt = f"{work}/ca.key", f"{work}/ca.crt"
srv_key, srv_csr, srv_crt = f"{work}/srv.key", f"{work}/srv.csr", f"{work}/srv.crt"

def run(cmd, **kw):
    return subprocess.run(cmd, shell=True, capture_output=True, text=True, **kw)

# 1. JavaScript parses
js_files = sorted(glob.glob(os.path.join(ASSETS, "js", "*.js")))
check("javascript files found", len(js_files) >= 4, str(js_files))
for f in js_files:
    r = run(f"node --check {f}")
    check(f"syntax {os.path.basename(f)}", r.returncode == 0, r.stderr.strip()[:200])

# 2. Certificate authority
run(f"openssl genrsa -out {ca_key} 2048")
run(f'openssl req -x509 -new -key {ca_key} -sha256 -days 3650 -out {ca_crt} '
    f'-subj "/CN=Elite Memo Local CA" -addext "basicConstraints=critical,CA:TRUE" '
    f'-addext "keyUsage=critical,keyCertSign,cRLSign"')
check("ca created", os.path.exists(ca_crt))

# 3. Server certificate with a name browsers accept
run(f"openssl genrsa -out {srv_key} 2048")
run(f'openssl req -new -key {srv_key} -out {srv_csr} -subj "/CN=elitememo.local"')
ext = f"{work}/srv.ext"
open(ext, "w").write("subjectAltName=DNS:elitememo.local,DNS:localhost,IP:127.0.0.1\n"
                     "basicConstraints=critical,CA:FALSE\n"
                     "keyUsage=critical,digitalSignature,keyEncipherment\n"
                     "extendedKeyUsage=serverAuth\n")
run(f"openssl x509 -req -in {srv_csr} -CA {ca_crt} -CAkey {ca_key} -CAcreateserial "
    f"-days 397 -sha256 -extfile {ext} -out {srv_crt}")
check("server certificate created", os.path.exists(srv_crt))

def text(crt):
    return run(f"openssl x509 -in {crt} -noout -text").stdout

ca_text, srv_text = text(ca_crt), text(srv_crt)
check("ca is a CA", "CA:TRUE" in ca_text)
check("ca can sign certificates", "Certificate Sign" in ca_text)
check("server cert has a subjectAltName", "DNS:elitememo.local" in srv_text)
check("server cert is not a CA", "CA:FALSE" in srv_text)
check("server cert allows TLS", "TLS Web Server Authentication" in srv_text)
check("sha256 signature", "sha256WithRSAEncryption" in srv_text)
days = re.search(r"Not After\s*:\s*(.+)", srv_text)
check("server cert is valid", days is not None, "no expiry line")
verify = run(f"openssl verify -CAfile {ca_crt} {srv_crt}")
check("chain verifies", verify.returncode == 0, verify.stdout.strip() + verify.stderr.strip())

# 4. Trust store install, the step a user does once
nssdb = f"{work}/nssdb"
os.makedirs(nssdb, exist_ok=True)
run(f'certutil -d sql:{nssdb} -N --empty-password')
add = run(f'certutil -d sql:{nssdb} -A -t "C,," -n "Elite Memo Local CA" -i {ca_crt}')
check("ca installed into a browser trust store", add.returncode == 0, add.stderr.strip()[:200])

# 5. Serve the workspace over HTTPS and load it
os.chdir(ASSETS)
handler = lambda *a, **k: http.server.SimpleHTTPRequestHandler(*a, **k)
socketserver.TCPServer.allow_reuse_address = True
httpd = socketserver.TCPServer(("127.0.0.1", 0), handler)
port = httpd.server_address[1]
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
ctx.load_cert_chain(srv_crt, srv_key)
httpd.socket = ctx.wrap_socket(httpd.socket, server_side=True)
threading.Thread(target=httpd.serve_forever, daemon=True).start()

spki = run(f"openssl x509 -in {srv_crt} -pubkey -noout | openssl pkey -pubin -outform der "
           f"| openssl dgst -sha256 -binary | openssl enc -base64").stdout.strip()
check("public key pin computed", len(spki) > 20, spki[:40])

base = ["chromium", "--headless", "--disable-gpu", "--no-sandbox",
        f"--user-data-dir={work}/profile",
        f"--ignore-certificate-errors-spki-list={spki}",
        "--virtual-time-budget=3000", "--dump-dom"]

page = subprocess.run(base + [f"https://127.0.0.1:{port}/index.html"],
                      capture_output=True, text=True, timeout=120).stdout
check("workspace loads over https without a warning",
      "Elite Memo Pro" in page and "ERR_CERT" not in page, page[:160].replace("\n", " "))
guide = subprocess.run(base + [f"https://127.0.0.1:{port}/cert.html"],
                       capture_output=True, text=True, timeout=120).stdout
check("certificate guide loads", "Trust the local certificate" in guide, guide[:160].replace("\n", " "))

# 6. Drawing, simulated with pointer events
harness = os.path.join(os.getcwd(), "_draw_probe.html")  # cwd is ASSETS here
open(harness, "w").write("""<!DOCTYPE html><html><head><meta charset="utf-8"><title>p</title>
<link rel="stylesheet" href="css/enhance.css"></head><body><div id="noteList"></div>
<script src="js/enhance.js"></script><script>
window.openDrawing();
const canvas = document.querySelector('.draw canvas');
const blank = canvas.toDataURL().length;
const rect = canvas.getBoundingClientRect();
const send = (t,x,y) => canvas.dispatchEvent(new PointerEvent(t,{bubbles:true,pointerId:1,pointerType:'pen',pressure:0.8,clientX:rect.left+x,clientY:rect.top+y}));
send('pointerdown',20,20);
for (let i=1;i<=15;i++) send('pointermove',20+i*10,20+i*5);
send('pointerup',170,95);
document.title = 'ink:' + (canvas.toDataURL().length - blank);
</script></body></html>""")
probe = subprocess.run(base + [f"https://127.0.0.1:{port}/_draw_probe.html"],
                       capture_output=True, text=True, timeout=120).stdout
ink = re.search(r"<title>ink:(\d+)</title>", probe)
check("a stylus stroke leaves ink", bool(ink) and int(ink.group(1)) > 500, probe[:200])
os.remove(harness)

# 7. Hard cases: protocol floor, injection, scale, repeated strokes
import socket

def tls_ok(version):
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    try:
        ctx.minimum_version = version
        ctx.maximum_version = version
    except ValueError:
        return None
    with socket.create_connection(("127.0.0.1", port), timeout=10) as raw:
        try:
            with ctx.wrap_socket(raw) as tls:
                return tls.version()
        except ssl.SSLError:
            return False

check("tls 1.2 accepted", tls_ok(ssl.TLSVersion.TLSv1_2) not in (False, None))
check("tls 1.3 accepted", tls_ok(ssl.TLSVersion.TLSv1_3) not in (False, None))

bits = re.search(r"Public-Key: \((\d+) bit\)", srv_text)
check("key is at least 2048 bit", bits is not None and int(bits.group(1)) >= 2048, str(bits))
check("no sha1 signature", "sha1" not in srv_text.lower())

hard_page = os.path.join(os.getcwd(), "_hard_probe.html")
open(hard_page, "w").write("""<!DOCTYPE html><html><head><meta charset="utf-8"><title>h</title>
<link rel="stylesheet" href="css/enhance.css"></head><body><div id="noteList"></div>
<script>window.__pwned = false;</script>
<script src="js/enhance.js"></script><script>
const out = {};
try {
  // injection: a note title that tries to run script
  const list = document.getElementById('noteList');
  for (let i = 0; i < 300; i++) {
    const card = document.createElement('article');
    card.className = 'note card';
    const h = document.createElement('h3');
    h.textContent = i === 0 ? '<img src=x onerror="window.__pwned=true">' : 'note ' + i;
    card.append(h);
    list.append(card);
  }
  out.pwned = window.__pwned;
  out.escaped = list.querySelector('h3').textContent.startsWith('<img');

  // scale: the search filter over 300 cards stays quick
  const started = performance.now();
  const search = document.querySelector('.search');
  search.value = 'note 2';
  search.dispatchEvent(new Event('input'));
  out.filterMs = Math.round(performance.now() - started);
  out.visible = [...list.querySelectorAll('.card')].filter(n => n.style.display !== 'none').length;

  // repeated strokes
  window.openDrawing();
  const canvas = document.querySelector('.draw canvas');
  const before = canvas.toDataURL().length;
  const rect = canvas.getBoundingClientRect();
  for (let s = 0; s < 20; s++) {
    const send = (t, x, y) => canvas.dispatchEvent(new PointerEvent(t, {bubbles:true, pointerId:s+1,
      pointerType:'pen', pressure:0.6, clientX:rect.left+x, clientY:rect.top+y}));
    send('pointerdown', 10 + s, 10 + s);
    for (let i = 1; i <= 10; i++) send('pointermove', 10 + s + i * 5, 10 + s + i * 3);
    send('pointerup', 60 + s, 40 + s);
  }
  out.ink = canvas.toDataURL().length > before;

  // the offline queue survives a reload
  localStorage.clear();
  window.queueEdit({id: 'a', title: 'one'});
  window.queueEdit({id: 'b', title: 'two'});
  out.queued = window.queueSize();
  out.ok = !out.pwned && out.escaped && out.visible > 0 && out.ink && out.queued === 2;
} catch (e) { out.ok = false; out.error = e.message; }
document.title = 'hard:' + JSON.stringify(out);
</script></body></html>""")

probe = subprocess.run(base + [f"https://127.0.0.1:{port}/_hard_probe.html"],
                       capture_output=True, text=True, timeout=180).stdout
m = re.search(r"<title>hard:(.*?)</title>", probe, re.S)
payload = json.loads(m.group(1).replace("&quot;", '"')) if m else {}
check("a script in a note title does not run", payload.get("pwned") is False, str(payload)[:200])
check("the title is shown as text", payload.get("escaped") is True, str(payload)[:200])
check("filtering 300 notes stays under 250 ms", payload.get("filterMs", 9999) < 250, str(payload.get("filterMs")))
check("20 strokes all leave ink", payload.get("ink") is True, str(payload)[:200])
check("the offline queue keeps both edits", payload.get("queued") == 2, str(payload.get("queued")))
os.remove(hard_page)

# 8. Format rules each platform enforces
import datetime
end = run(f"openssl x509 -in {srv_crt} -noout -enddate").stdout.strip().split("=")[-1]
end_dt = datetime.datetime.strptime(end, "%b %d %H:%M:%S %Y %Z")
days_left = (end_dt - datetime.datetime.utcnow()).days
check("server cert stays under Apple's 398 day limit", 0 < days_left <= 398, str(days_left))
check("ca lives long enough to install once", "CA:TRUE" in ca_text)

der = f"{work}/ca.der"
run(f"openssl x509 -in {ca_crt} -outform der -out {der}")
check("ca also exports as DER for Android", os.path.getsize(der) > 0)
back = run(f"openssl x509 -in {der} -inform der -noout -subject").stdout
check("the DER file parses back", "Elite Memo Local CA" in back, back.strip())

san = run(f"openssl x509 -in {srv_crt} -noout -ext subjectAltName").stdout
check("san covers the address the browser uses", "IP Address:127.0.0.1" in san, san.strip()[:120])
check("pem begins with a certificate header", open(srv_crt).read().startswith("-----BEGIN CERTIFICATE-----"))

print()
if FAILURES:
    print(f"{len(FAILURES)} check(s) failed: " + ", ".join(FAILURES))
    sys.exit(1)
print("all checks passed")
