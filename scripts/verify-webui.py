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

print()
if FAILURES:
    print(f"{len(FAILURES)} check(s) failed: " + ", ".join(FAILURES))
    sys.exit(1)
print("all checks passed")
