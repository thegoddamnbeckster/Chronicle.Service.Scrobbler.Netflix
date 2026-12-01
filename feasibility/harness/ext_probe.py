"""Feasibility only: can a Brave extension's worker send to Chronicle over plain HTTP?

Loads a throwaway extension into a throwaway headless Brave profile. The scrobble goes to the
local TEST copy only; the LAN address gets one unauthenticated GET.

Usage: python ext_probe.py <state dir> <lan url of any Chronicle> [path to brave.exe]
"""
import json, secrets, subprocess, sys, time, urllib.request
from pathlib import Path
from urllib.parse import urlsplit

BASE = 'http://127.0.0.1:17979'
state = Path(sys.argv[1])
lan = sys.argv[2].rstrip('/')
brave = sys.argv[3] if len(sys.argv) > 3 else r'C:\Program Files\BraveSoftware\Brave-Browser\Application\brave.exe'

WORKER = """importScripts('config.js');
(async () => {
  let lan = 'fail';
  try { lan = String((await fetch(CONFIG.lan + '/api/v1/users/me')).status); } catch (e) {}
  await fetch(CONFIG.base + '/api/v1/scrobble', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-API-Key': CONFIG.key },
    body: JSON.stringify({ title: 'Extension probe ' + CONFIG.run + ' lan ' + lan,
      mediaType: 'movie', progressPercent: 12, deviceName: CONFIG.device })
  });
})();
"""


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=None if body is None else json.dumps(body).encode())
    req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read().decode())['data']


account = json.loads((state / 'test-account.json').read_text())
token = call('POST', '/api/v1/auth/login', account)['token']
run = secrets.token_hex(3)
device = 'Brave probe ' + run
code = call('POST', '/api/v1/auth/device', {'deviceName': device})['code']
call('POST', f'/api/v1/auth/device/{code}/approve', {}, token)
key = call('GET', f'/api/v1/auth/device/{code}/poll')['apiKey']

ext = state / 'ext-probe'
ext.mkdir(exist_ok=True)
hosts = [f'http://{urlsplit(u).hostname}/*' for u in (BASE, lan)]
(ext / 'manifest.json').write_text(json.dumps({
    'manifest_version': 3, 'name': 'Chronicle probe', 'version': '0.1',
    'host_permissions': hosts, 'background': {'service_worker': 'worker.js'}}))
(ext / 'worker.js').write_text(WORKER)
(ext / 'config.js').write_text('const CONFIG = ' + json.dumps(
    {'base': BASE, 'lan': lan, 'key': key, 'run': run, 'device': device}) + ';')

browser = subprocess.Popen([brave, '--headless=new', f'--user-data-dir={state / ("brave-" + run)}',
                            f'--load-extension={ext}', '--no-first-run', '--no-default-browser-check',
                            'about:blank'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
found = None
try:
    for _ in range(30):
        time.sleep(1)
        found = next((s for s in call('GET', '/api/v1/scrobble/active', token=token)
                      if s['deviceName'] == device), None)
        if found:
            break
finally:
    subprocess.run(['taskkill', '/PID', str(browser.pid), '/T', '/F'], capture_output=True)
    (ext / 'config.js').unlink()

print('worker reached test Chronicle:', bool(found))
if found:
    print(json.dumps(found))
