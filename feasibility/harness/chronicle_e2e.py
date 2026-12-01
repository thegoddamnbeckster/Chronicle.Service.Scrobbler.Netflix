"""Feasibility only: exercise the planned Netflix scrobble flow against a THROWAWAY Chronicle.

Refuses to run against anything but the local test port. Usage: python chronicle_e2e.py <state dir>
"""
import json, secrets, sys, time, urllib.request, urllib.error
from datetime import datetime, timedelta, timezone
from pathlib import Path

BASE = 'http://127.0.0.1:17979'   # test copy only; the live server is on another port
STATE = Path(sys.argv[1]) / 'test-account.json'
LENGTH = 5368                     # Lucy, as measured by replay.py


def call(method, path, body=None, token=None, key=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=None if body is None else json.dumps(body).encode())
    req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    if key:
        req.add_header('X-API-Key', key)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            text = r.read().decode()
            return r.status, json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        return e.code, json.loads(text) if text.startswith('{') else text


def scrobble(key, title, percent, device, year=None, stamp=None):
    body = {'title': title, 'mediaType': 'movie', 'progressPercent': percent, 'deviceName': device}
    if year:
        body['year'] = year
    if stamp:
        body['timestamp'] = stamp.strftime('%Y-%m-%dT%H:%M:%S.%fZ')
    status, reply = call('POST', '/api/v1/scrobble', body, key=key)
    assert status == 200, (status, reply)
    return reply['data']


def active(token):
    status, reply = call('GET', '/api/v1/scrobble/active', token=token)
    assert status == 200, (status, reply)
    return {s['deviceName']: s for s in reply['data']}


def sign_in():
    if STATE.exists():
        acc = json.loads(STATE.read_text())
        status, reply = call('POST', '/api/v1/auth/login', acc)
    else:
        acc = {'username': 'nftest', 'password': secrets.token_urlsafe(18)}
        STATE.write_text(json.dumps(acc))
        status, reply = call('POST', '/api/v1/auth/register', acc)
    assert status == 200, (status, reply)
    return reply['data']['token'], reply['data']['user']


def pair(token, name):
    status, reply = call('POST', '/api/v1/auth/device', {'deviceName': name})
    assert status == 200, (status, reply)
    code = reply['data']['code']
    print('pair: code length %d, link ends /a/<code>: %s' % (len(code), reply['data']['verificationUrl'].endswith('/a/' + code)))
    print('  before approval:', call('GET', f'/api/v1/auth/device/{code}/poll')[1]['data']['status'])
    status, reply = call('POST', f'/api/v1/auth/device/{code}/approve', {}, token=token)
    assert status == 200, (status, reply)
    first = call('GET', f'/api/v1/auth/device/{code}/poll')[1]['data']
    again = call('GET', f'/api/v1/auth/device/{code}/poll')[1]['data']
    print('  after approval: %s, key returned: %s, key returned twice: %s'
          % (first['status'], bool(first.get('apiKey')), bool(again.get('apiKey'))))
    return first['apiKey']


token, user = sign_in()
key = pair(token, 'Test TV')
print('key reaches users/me:', call('GET', '/api/v1/users/me', key=key)[0])
print('key reaches admin settings:', call('GET', '/api/v1/settings/tunables', key=key)[0])
print('set threshold 90:', call('PUT', '/api/v1/settings/tunables/tuning.scrobble.watched_percent', {'value': 90}, token=token)[0])

print('\n-- live Lucy viewing, no year, no timestamp (as the TV app would send)')
ids = set()
for pos in (425, 455, 4700, 4825, 4835, 5091):
    pct = round(100 * pos / LENGTH, 2)
    r = scrobble(key, 'Lucy', pct, 'Test TV')
    ids.add(r['mediaItemId'])
    s = active(token).get('Test TV')
    print('sent %6.2f%% watched=%-5s banner=%s' % (pct, r['markedAsWatched'],
          s and (s['mediaItemName'], s['progressPercent'], s['elapsedMinutes'], s['runtimeMinutes'])))
print('one library item for the whole viewing:', len(ids) == 1)

print('\n-- timestamps')
now = datetime.now(timezone.utc)
scrobble(key, 'Clock Ahead Film', 10, 'Clock ahead 1h', stamp=now + timedelta(hours=1))
scrobble(key, 'Clock Behind Film', 10, 'Clock behind 1h', stamp=now - timedelta(hours=1))
r = scrobble(key, 'Queued Film', 95, 'Offline replay', stamp=now - timedelta(hours=3))
seen = active(token)
for name in ('Test TV', 'Clock ahead 1h', 'Clock behind 1h', 'Offline replay'):
    print('in banner: %-16s %s' % (name, name in seen))
print('queued old completion marked watched:', r['markedAsWatched'])

print('\n-- matching')
RUN = secrets.token_hex(3)   # fresh titles each run, so old stubs cannot interfere
a = scrobble(key, f'Remake {RUN}', 10, 'Match', year=1980)['mediaItemId']
b = scrobble(key, f'Remake {RUN}', 10, 'Match', year=2019)['mediaItemId']
c = scrobble(key, f'Remake {RUN}', 12, 'Match')['mediaItemId']
print('two years make two items:', a != b, '| no year goes to:', {a: '1980', b: '2019'}.get(c, 'a third item'))
d = scrobble(key, f'Lone Film {RUN}', 10, 'Match', year=2014)['mediaItemId']
e = scrobble(key, f'Lone Film {RUN}', 11, 'Match')['mediaItemId']
f = scrobble(key, f'Lone Film {RUN}', 12, 'Match', year=2015)['mediaItemId']
g = scrobble(key, f'lone film {RUN}', 13, 'Match')['mediaItemId']
h = scrobble(key, f'Lone Film {RUN}!', 13, 'Match')['mediaItemId']
print('no year reuses the single item:', d == e, '| year off by one reuses it:', d == f,
      '| case ignored:', d == g, '| extra punctuation ignored:', d == h)

print('\n-- late arrival of a queued event')
now = datetime.now(timezone.utc)
q = scrobble(key, f'Resume Film {RUN}', 60, 'Match', stamp=now)['mediaItemId']
scrobble(key, f'Resume Film {RUN}', 20, 'Match', stamp=now - timedelta(hours=2))
status, reply = call('POST', '/api/v1/scrobble/resume', {'mediaItemId': q, 'title': f'Resume Film {RUN}', 'mediaType': 'movie'}, key=key)
print('resume position after an older event arrives late:', status, reply.get('data'))

print('\n-- banner expiry (window shortened to 10 s)')
call('PUT', '/api/v1/settings/tunables/tuning.scrobble.active_session_seconds', {'value': 10}, token=token)
scrobble(key, 'Lucy', 50, 'Test TV')
print('right after a send:', 'Test TV' in active(token))
time.sleep(12)
print('12 s later with nothing sent (paused):', 'Test TV' in active(token))
call('PUT', '/api/v1/settings/tunables/tuning.scrobble.active_session_seconds', {'value': None}, token=token)
