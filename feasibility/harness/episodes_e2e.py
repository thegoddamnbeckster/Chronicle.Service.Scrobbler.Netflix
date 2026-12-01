"""Feasibility only: how the THROWAWAY Chronicle files Netflix episode scrobbles.

Usage: python episodes_e2e.py <state dir>
"""
import json, secrets, sys, urllib.request
from pathlib import Path

BASE = 'http://127.0.0.1:17979'   # test copy only
account = json.loads((Path(sys.argv[1]) / 'test-account.json').read_text())


def call(method, path, body=None, token=None, key=None):
    req = urllib.request.Request(BASE + path, method=method,
                                 data=None if body is None else json.dumps(body).encode())
    req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    if key:
        req.add_header('X-API-Key', key)
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read().decode())['data']


token = call('POST', '/api/v1/auth/login', account)['token']
run = secrets.token_hex(3)
device = 'Episode probe ' + run
code = call('POST', '/api/v1/auth/device', {'deviceName': device})['code']
call('POST', f'/api/v1/auth/device/{code}/approve', {}, token=token)
key = call('GET', f'/api/v1/auth/device/{code}/poll')['apiKey']


def play(label, title, episode, percent, year=None, ext=None, name=None):
    body = {'title': title, 'mediaType': 'episode', 'season': 3, 'episode': episode,
            'progressPercent': percent, 'deviceName': device}
    if name:
        body['episodeTitle'] = name
    if year:
        body['year'] = year
    if ext:
        body['externalIds'] = {'netflix': ext}
    reply = call('POST', '/api/v1/scrobble', body, key=key)
    now = next(s for s in call('GET', '/api/v1/scrobble/active', token=token)
               if s['deviceName'] == device)
    parents = [(a.get('id'), a.get('name')) for a in now.get('ancestors') or []]
    print(f'{label}: item {now["mediaItemId"]} "{now["mediaItemName"]}" S{now["season"]}E{now["episode"]}'
          f' watched={reply.get("markedAsWatched")} under={parents}')


show, ext = f'Probe Show {run}', 'show-' + run
play('1 first sight, show id + start year', show, 1, 42, 2008, ext, 'No Mas')
play('2 next episode, past threshold    ', show, 2, 95, 2008, ext, 'Caballo')
play('3 same episode, title only        ', show, 1, 50)
play('4 title with a later season year  ', show, 1, 51, 2010)
play('5 later year but show id present  ', show, 1, 52, 2010, ext)
