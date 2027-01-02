#!/usr/bin/env python3
"""Single-person StillBrief plan sync. No external Python dependencies."""
import argparse
import datetime as dt
import hashlib
import hmac
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import sqlite3
import ssl
import subprocess
import tempfile
import threading
import time
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

BASE = Path(__file__).resolve().parent
ID = re.compile(r"[A-Za-z0-9_-]{1,64}")
ASSETS = {"/": ("index.html", "text/html"), "/app.js": ("app.js", "application/javascript"),
          "/style.css": ("style.css", "text/css")}


def valid_name(value, length):
    return isinstance(value, str) and len(value.encode('utf-16-le')) <= length * 2 and not any(ord(c) < 32 for c in value)


def validate(payload):
    if not isinstance(payload, dict) or set(payload) != {'date', 'base', 'slots'}:
        raise ValueError()
    day, base, slots = payload['date'], payload['base'], payload['slots']
    if not isinstance(day, str) or dt.date.fromisoformat(day).isoformat() != day or not isinstance(base, str) or (base and not ID.fullmatch(base)):
        raise ValueError()
    if not isinstance(slots, list) or len(slots) > 96:
        raise ValueError()
    previous, ids = 0, set()
    for s in slots:
        if (not isinstance(s, dict) or set(s)-{'fixed'} != {'id', 'from', 'until', 'project', 'title', 'name'}
                or ('fixed' in s and s['fixed'] is not True)):
            raise ValueError()
        for key in ('id', 'project'):
            if not isinstance(s[key], str) or not ID.fullmatch(s[key]) or s[key] in (
                    '__proto__', 'prototype', 'constructor', 'toString', 'valueOf', 'hasOwnProperty',
                    'isPrototypeOf', 'propertyIsEnumerable', 'toLocaleString'):
                raise ValueError()
        if s['id'] in ids or not valid_name(s['title'], 64) or not valid_name(s['name'], 18) or not s['name'].strip():
            raise ValueError()
        if type(s['from']) is not int or type(s['until']) is not int or not previous <= s['from'] < s['until'] <= 1440:
            raise ValueError()
        ids.add(s['id'])
        previous = s['until']
    return day, base, slots


# V2 focus state is a clock plus completed active intervals. Paused time is never
# reconstructed from the last poll. Only references to existing plans travel here.
def validate_clock(payload):
    clock = payload['clock']
    fields = {'since', 'spans', 'left', 'mode', 'rounds', 'deadline', 'project', 'slot'}
    if not isinstance(clock, dict) or set(clock) != fields:
        raise ValueError()
    state = payload['state']
    since, left, spans = clock['since'], clock['left'], clock['spans']
    if (any(type(clock[k]) is not int or not 0 <= clock[k] < 10**13
            for k in ('since', 'left', 'rounds', 'deadline')) or
            clock['mode'] not in ('SINGLE', 'LOOP') or clock['rounds'] > 999 or
            (clock['mode'] == 'SINGLE' and clock['rounds'] != 1) or
            not 1 <= left <= 180 * 60_000 or
            any(not isinstance(clock[k], str) or (clock[k] and not ID.fullmatch(clock[k]))
                for k in ('project', 'slot')) or
            (state == 'running') != (since > 0) or
            payload['edge'] != (since + left if since else 0) or
            not isinstance(spans, list) or len(spans) > 1024):
        raise ValueError()
    previous = spent = 0
    now = int(time.time()*1000)
    for span in spans:
        if (not isinstance(span, list) or len(span) != 2 or any(type(t) is not int for t in span)
                or not previous <= span[0] < span[1] <= now+300000):
            raise ValueError()
        spent += span[1] - span[0]
        previous = span[1]
    if spent > 366*86400000 or (since and not previous <= since <= now+300000):
        raise ValueError()


def clock_end(focus):
    clock = focus['clock']
    ends = [clock['deadline']]
    if clock['since'] and clock['rounds']:
        ends.append(focus['edge'] + (clock['rounds']-1) * focus['minutes'] * 60000)
    return min((at for at in ends if at), default=0)


class PairInvites:
    """One outstanding invitation per personal server, never persisted."""
    TTL = 600

    def __init__(self):
        self.lock = threading.Lock()
        self.code = None
        self.deadline = 0
        self.used = False

    def handle(self, payload, profile, claim=False):
        if not isinstance(payload, dict):
            raise ValueError()
        with self.lock:
            # Desktop 1.1.0 only accepts exactly 120 seconds. New clients request ten minutes.
            if not claim and payload in ({'action': 'issue'}, {'action': 'issue', 'ttl': self.TTL}):
                ttl = self.TTL if 'ttl' in payload else 120
                if 'url' not in profile:
                    return 409, {'error': 'no_origin'}
                self.code = secrets.token_urlsafe(32)
                self.deadline = time.monotonic() + ttl
                self.used = False
                return 200, {'code': self.code, 'ttl': ttl}
            code = payload.get('code')
            matches = (self.code is not None and time.monotonic() < self.deadline and
                       isinstance(code, str) and code.isascii() and hmac.compare_digest(self.code, code))
            if claim:
                if not matches or self.used or set(payload) != {'code'}:
                    return 410, {'error': 'expired'}
                self.used = True
                return 200, profile
            if payload.get('action') == 'cancel' and matches:
                self.code = None
                matches = False
            elif payload.get('action') not in ('cancel', 'status'):
                raise ValueError()
            return 200, {'state': 'expired' if not matches else 'used' if self.used else 'waiting'}


def proposals(items, text):
    # Titles can only repeat a short part of the already shared summary.
    # Notification IDs, original bodies and sender fields are never accepted.
    if not isinstance(items, list) or len(items) > 3:
        raise ValueError()
    seen = set()
    for item in items:
        if not isinstance(item, dict) or set(item) != {'id', 'title', 'date', 'start', 'end'}:
            raise ValueError()
        if any(not isinstance(v, str) for v in item.values()):
            raise ValueError()
        key, title, day, start, end = (item[k] for k in ('id', 'title', 'date', 'start', 'end'))
        if (not key.startswith("msg-") or not ID.fullmatch(key) or key in seen
                or not title or not valid_name(title, 64) or title not in text
                or (day and dt.date.fromisoformat(day).isoformat() != day)):
            raise ValueError()
        minute = r"(?:[01][0-9]|2[0-3]):[0-5][0-9]"
        if ((start and not re.fullmatch(minute, start)) or
                (end and (not start or end <= start or (end != '24:00' and not re.fullmatch(minute, end))))):
            raise ValueError()
        seen.add(key)
    return json.dumps(items, sort_keys=True, ensure_ascii=False)


class Plans:
    def __init__(self, folder):
        self.invites = PairInvites()
        self.changed = threading.Condition()
        self.path = folder / 'plans.sqlite3'
        with closing(sqlite3.connect(self.path)) as db:
            db.execute("CREATE TABLE IF NOT EXISTS plans(day TEXT PRIMARY KEY, rev TEXT NOT NULL, slots TEXT NOT NULL)")

            db.execute("CREATE TABLE IF NOT EXISTS focus(id INTEGER PRIMARY KEY, payload TEXT NOT NULL, seen INTEGER NOT NULL)")

            db.execute("CREATE TABLE IF NOT EXISTS sessions(id TEXT PRIMARY KEY, closed INTEGER, payload TEXT)")
            db.execute("CREATE TABLE IF NOT EXISTS briefs(id TEXT PRIMARY KEY, stamp INTEGER, body TEXT, suggestions TEXT)")

    def focus(self, payload=None, tag=None):
        # Legacy desktops renew a short lease. A shared timer can outlive either app.
        with self.changed:
            def read():
                with closing(sqlite3.connect(self.path)) as db:
                    row = db.execute("SELECT payload,seen FROM focus WHERE id=1").fetchone()
                if not row:
                    return dict(rev='', session='', state='stopped', ack='')
                current = json.loads(row[0])
                if current['state'] == 'stopped' and time.time()-row[1] > 30*86400:
                    with closing(sqlite3.connect(self.path)) as db, db:
                        db.execute("DELETE FROM focus WHERE id=1")
                    return dict(rev='', session='', state='stopped', ack='')
                if current['state'] != 'stopped' and 'clock' in current:
                    clock = current['clock']
                    end = clock_end(current)
                    if end and end <= int(time.time()*1000):
                        if 0 < clock['since'] < end:
                            clock['spans'].append([clock['since'], end])
                        clock['since'] = 0
                        current.update(state='stopped', edge=0, closedAt=end, rev=secrets.token_hex(16), ack='')
                        save(current)
                elif current['state'] != 'stopped' and time.time() - row[1] > 300:
                    current.update(state='stopped', rev='expired_' + current['rev'], ack='')
                    save(current)
                return current

            def save(value):
                with closing(sqlite3.connect(self.path)) as db, db:
                    db.execute("INSERT OR REPLACE INTO focus VALUES(1,?,?)", (json.dumps(value), int(time.time())))
                    if 'clock' in value and value['state'] == 'stopped':
                        db.execute("INSERT OR IGNORE INTO sessions VALUES(?,?,?)",
                                   (value['session'], int(time.time()*1000), json.dumps(value)))
                self.changed.notify_all()

            current = read()
            if payload is None:
                if tag and tag == '"' + current['rev'] + '"':
                    self.changed.wait(24)
                    current = read()
                    if tag == '"' + current['rev'] + '"':
                        return 304, current
                return 200, current
            if not isinstance(payload, dict) or not isinstance(payload.get('base'), str):
                raise ValueError()
            modern = 'clock' in payload
            if modern and all(current.get(k) == payload.get(k) for k in
                              ('session', 'state', 'minutes', 'edge', 'clock')) and len(payload) == 6:
                return 200, current
            fresh = modern and current['state'] == 'stopped' and payload['base'] == '' and (
                current['session'] != payload.get('session'))
            if not fresh and payload['base'] != current['rev']:
                return 409, current
            if set(payload) == {'base', 'ack'} and current['rev'] and payload['ack'] in ('applied', 'busy', 'disabled'):
                # A phone must not extend the desktop lease.
                current['ack'] = payload['ack']
                with closing(sqlite3.connect(self.path)) as db, db:
                    db.execute("UPDATE focus SET payload=? WHERE id=1", (json.dumps(current),))
                self.changed.notify_all()
                return 200, current
            if set(payload) - {'clock'} != {'base', 'session', 'state', 'minutes', 'edge'}:
                raise ValueError()
            session, state = payload['session'], payload['state']
            minutes, edge = payload['minutes'], payload['edge']
            if (not isinstance(session, str) or not ID.fullmatch(session) or
                    state not in ('running', 'paused', 'stopped') or
                    type(minutes) is not int or not 1 <= minutes <= 180 or
                    type(edge) is not int or not 0 <= edge < 10**13):
                raise ValueError()
            if current['state'] != 'stopped' and current['session'] != session:
                return 409, current
            next_state = dict(session=session, state=state, minutes=minutes, edge=edge)
            if modern:
                validate_clock(payload)
                with closing(sqlite3.connect(self.path)) as db:
                    if db.execute("SELECT 1 FROM sessions WHERE id=?", (session,)).fetchone():
                        return 409, current
                clock = payload['clock']
                if current.get('clock') and current['session'] == session:
                    spans = current['clock']['spans']
                    if clock['spans'][:len(spans)] != spans:
                        raise ValueError()
                    if state == 'stopped' and current['state'] == 'paused' and clock['spans'] == spans:
                        next_state['closedAt'] = int(time.time()*1000)
                next_state['clock'] = clock
            elif current.get('clock') and current['session'] == session:
                return 409, current
            if all(current.get(k) == v for k, v in next_state.items()):
                with closing(sqlite3.connect(self.path)) as db, db:
                    db.execute("UPDATE focus SET seen=? WHERE id=1", (int(time.time()),))
                return 200, current
            next_state.update(rev=secrets.token_hex(16), ack='')
            save(next_state)
            return 200, next_state

    def brief(self, payload):
        if not isinstance(payload, dict) or set(payload) - {'suggestions'} != {'id', 'at', 'text'}:
            raise ValueError()
        key, at, text = payload['id'], payload['at'], payload['text']
        now = int(time.time()*1000)
        if (not isinstance(key, str) or not ID.fullmatch(key) or type(at) is not int or
                at > now+300000 or not isinstance(text, str) or not text.strip() or
                not valid_name(text.replace('\n', ' '), 1200)):
            raise ValueError()
        ideas = proposals(payload.get('suggestions', []), text)
        if at <= now-86400000:
            return 200, {'expired': True}
        with self.changed:
            with closing(sqlite3.connect(self.path)) as db, db:
                inserted = db.execute("INSERT OR IGNORE INTO briefs VALUES(?,?,?,?)", (key, at, text, ideas)).rowcount
                if not inserted and (at, text, ideas) != db.execute(
                        "SELECT stamp,body,suggestions FROM briefs WHERE id=?", (key,)).fetchone():
                    return 409, {'error': 'conflict'}
                db.execute("DELETE FROM briefs WHERE stamp<=?", (now-86400000,))
            if inserted:
                self.changed.notify_all()
        return 200, {'id': key}

    def relay(self, previous=None, briefs=False):
        def read():
            focus = self.focus()[1]
            now = int(time.time()*1000)
            with closing(sqlite3.connect(self.path)) as db, db:
                db.execute("DELETE FROM briefs WHERE stamp<=?", (now-86400000,))
                db.execute("DELETE FROM sessions WHERE closed<=?", (now-30*86400000,))
                sessions = [json.loads(row[0]) for row in db.execute(
                    "SELECT payload FROM sessions ORDER BY closed DESC, rowid DESC LIMIT 120")]
                messages = []
                if briefs:
                    for key, stamp, text, ideas in db.execute(
                            "SELECT id,stamp,body,suggestions FROM briefs ORDER BY stamp DESC, id DESC LIMIT 40"):
                        item = dict(id=key, at=stamp, text=text)
                        if ideas != '[]':
                            item['suggestions'] = json.loads(ideas)
                        messages.append(item)
            data = dict(focus=focus, history=sessions)
            if briefs:
                data['briefs'] = messages
            tag = '"' + hashlib.sha256(json.dumps(data, sort_keys=True).encode()).hexdigest() + '"'
            return tag, data
        with self.changed:
            tag, data = read()
            if previous == tag:
                focus = data['focus']
                end = clock_end(focus) if focus.get('clock') and focus['state'] != 'stopped' else 0
                self.changed.wait(min(24, max(.01, end/1000-time.time())) if end else 24)
                tag, data = read()
            return tag, None if previous == tag else data


    def snapshot(self):
        return self.read_since(None)[1]

    def read_since(self, previous):
        with closing(sqlite3.connect(self.path)) as db:
            db.execute("BEGIN")
            digest = hashlib.sha256()
            for day, rev in db.execute("SELECT day,rev FROM plans ORDER BY day"):
                digest.update((day+rev).encode())
            tag = '"' + digest.hexdigest() + '"'
            if previous == tag:
                return tag, None
            return tag, {'days': {d: {'rev': r, 'slots': json.loads(s)}
                                  for d, r, s in db.execute("SELECT day,rev,slots FROM plans ORDER BY day")}}

    def commit(self, payload):
        day, base, slots = validate(payload)
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("SELECT rev,slots FROM plans WHERE day=?", (day,)).fetchone()
            rev, old = (row[0], json.loads(row[1])) if row else ('', [])
            if old == slots:
                return 200, {'rev': rev, 'slots': old}
            if rev != base:
                return 409, {'rev': rev, 'slots': old}
            # Keep empty days as tombstones, so an offline device can't revive a deleted schedule.
            rev = secrets.token_hex(16)
            db.execute("INSERT OR REPLACE INTO plans VALUES(?,?,?)", (day, rev, json.dumps(slots, ensure_ascii=False)))
            return 200, {'rev': rev, 'slots': slots}


class Handler(BaseHTTPRequestHandler):
    timeout = 15

    def log_message(self, *args):
        pass  # No request lines, query strings, or authentication material in the log.

    def reply(self, status, data, mime="application/json", tag=None):
        body = data if isinstance(data, bytes) else json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header('Content-Type', mime + '; charset=utf-8')
        if status != 304:
            self.send_header('Content-Length', str(len(body)))
        if tag is not None:
            self.send_header('ETag', tag)
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.send_header('Content-Security-Policy', "default-src 'self'; frame-ancestors 'none'; form-action 'none'; base-uri 'none'; object-src 'none'")
        self.end_headers()
        self.wfile.write(body)

    def authorized(self):
        supplied = self.headers.get('Authorization', '').encode()
        if hmac.compare_digest(supplied, self.server.auth):
            return True
        self.reply(401, {'error': 'unauthorized'})
        return False

    def do_GET(self):
        if self.path in ASSETS:
            name, mime = ASSETS[self.path]
            self.reply(200, (BASE / name).read_bytes(), mime)
        elif self.path == '/api/pair':
            if self.authorized():
                self.reply(200, self.server.profile)
        elif self.path in ('/api/relay', '/api/relay/desktop', '/api/briefs'):
            if self.authorized():
                try:
                    tag, data = self.server.plans.relay(self.headers.get("If-None-Match"), self.path != '/api/relay')
                    if data is not None and self.path == '/api/briefs':
                        data = {'briefs': data['briefs']}
                    self.reply(304 if data is None else 200, b"" if data is None else data, tag=tag)
                except sqlite3.Error:
                    self.reply(503, {'error': 'storage'})
                except (BrokenPipeError, ConnectionResetError):
                    self.close_connection = True
        elif self.path == '/api/focus':
            if self.authorized():
                try:
                    status, data = self.server.plans.focus(tag=self.headers.get('If-None-Match'))
                except sqlite3.Error:
                    return self.reply(503, {'error': 'storage'})
                try:
                    self.reply(status, b"" if status == 304 else data, tag='"' + data['rev'] + '"')
                except (BrokenPipeError, ConnectionResetError):
                    # The phone closed the pending long poll when the listener stopped.
                    self.close_connection = True
        elif self.path == '/api/plans':
            if self.authorized():
                try:
                    tag, data = self.server.plans.read_since(self.headers.get("If-None-Match"))
                except sqlite3.Error:
                    return self.reply(503, {'error': 'storage'})
                self.reply(304 if data is None else 200, b"" if data is None else data, tag=tag)
        else:
            self.reply(404, {})

    def do_POST(self):
        if self.path not in ('/api/plans', '/api/focus', '/api/briefs', '/api/pair', '/api/pair/claim'):
            return self.reply(404, {})
        claim = self.path == '/api/pair/claim'
        if not claim and not self.authorized():
            return
        try:
            size = int(self.headers.get('Content-Length', '0'))
            limit = 256 if self.path.startswith("/api/pair") else 131072
            if not 0 < size <= limit or self.headers.get_content_type() != 'application/json':
                return self.reply(400, {'error': 'payload'})
            payload = json.loads(self.rfile.read(size))
            if self.path == '/api/pair' or claim:
                result = self.server.plans.invites.handle(payload, self.server.profile, claim)
            elif self.path == '/api/briefs':
                result = self.server.plans.brief(payload)
            elif self.path == '/api/focus':
                if not isinstance(payload, dict):
                    raise ValueError()
                result = self.server.plans.focus(payload)
            else:
                result = self.server.plans.commit(payload)
        except (ValueError, TypeError, RecursionError, OverflowError):
            return self.reply(400, {'error': 'invalid'})
        except sqlite3.Error:
            return self.reply(503, {'error': 'storage'})
        self.reply(*result)


def access_token(root, rotate=False):
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    path = root / 'token'
    if not rotate and not path.exists() and (root / 'plans.sqlite3').exists():
        raise SystemExit('Missing token for existing database. Restore it or explicitly rotate it.')
    if rotate or not path.exists():
        tmp = root / '.token.tmp'
        tmp.write_text(secrets.token_urlsafe(32))
        tmp.replace(path)
    token = path.read_text().strip()
    if not re.fullmatch('[a-zA-Z0-9_-]{40,64}', token):
        raise SystemExit('Invalid token file')
    return token


def write_pair(root, profile):
    tmp = root / '.pair.tmp'
    tmp.write_text(json.dumps(profile))
    path = root / 'StillBrief-pair.json'
    tmp.replace(path)
    return path


def make_server(host, port, plans, token):
    server = ThreadingHTTPServer((host, port), Handler)
    server.plans = plans
    server.profile = {}
    server.auth = ('Bearer ' + token).encode()
    return server


def certificate(folder, address):
    ip = str(ipaddress.IPv4Address(address))
    cert, key = folder / "local.pem", folder / "key.pem"
    if not cert.exists() or not key.exists() or (folder / "ip").read_text() != ip:
        with tempfile.TemporaryDirectory(dir=folder) as tmp:
            conf = Path(tmp) / "openssl.cnf"
            conf.write_text("[req]\nprompt=no\ndistinguished_name=dn\nx509_extensions=ext\n[dn]\nCN=StillBrief\n"
                            "[ext]\nsubjectAltName=IP:" + ip + "\nbasicConstraints=critical,CA:FALSE\n"
                            "keyUsage=critical,digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\n")
            subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256", "-days", "365",
                            "-config", str(conf), "-keyout", str(Path(tmp)/'key'), "-out", str(Path(tmp)/'cert')],
                           stderr=subprocess.PIPE, check=True)
            (Path(tmp)/'key').replace(key)
            (Path(tmp)/'cert').replace(cert)
            (folder/'ip').write_text(ip)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(cert, key)
    return ctx, cert.read_text()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--data', type=Path, default=Path.home()/'.stillbrief-sync')
    parser.add_argument('--port', type=int, default=8765)
    parser.add_argument('--container', action='store_true', help='Listen on the private Compose network')
    parser.add_argument('--tls-port', type=int, default=8766)
    parser.add_argument("--export", type=Path, help="Export per-day JSON files for private backups, then exit")
    parser.add_argument('--rotate-token', action='store_true')
    group = parser.add_mutually_exclusive_group()
    group.add_argument('--lan', metavar='IP')
    group.add_argument('--origin', help='External HTTPS origin, with a reverse proxy to the loopback port')
    opts = parser.parse_args()
    os.umask(0o077)
    root = opts.data.expanduser().resolve()
    if opts.export:
        if not (root / "plans.sqlite3").is_file():
            parser.error("No database at --data")
        days = Plans(root).snapshot()['days']
        opts.export.mkdir(mode=0o700, parents=True, exist_ok=True)
        for day, content in days.items():
            dest = opts.export / (day + ".json")
            tmp = dest.with_suffix(".tmp")
            tmp.write_text(json.dumps(content, indent=2, ensure_ascii=False), encoding='utf-8')
            tmp.replace(dest)
        print("已导出计划天数", len(days))
        return
    token = access_token(root, opts.rotate_token)
    plans = Plans(root)
    if opts.container and not opts.origin:
        parser.error("The container requires --origin")
    server = make_server("0.0.0.0" if opts.container else "127.0.0.1", opts.port, plans, token)
    # Expose only the configured address, never derive it from a request Host header.
    server.profile = profile = {"token": token}
    url = 'http://127.0.0.1:' + str(server.server_port)
    if opts.lan:
        ip = opts.lan
        ctx, pem = certificate(root, ip)
        tls = make_server(ip, opts.tls_port, plans, token)
        tls.socket = ctx.wrap_socket(tls.socket, server_side=True)
        profile.update(url='https://'+ip+':'+str(tls.server_port), certificate=pem)
        tls.profile = profile
        threading.Thread(target=tls.serve_forever, daemon=True).start()
    elif opts.origin:
        address = urlsplit(opts.origin)
        if (address.scheme != 'https' or not address.hostname or address.username is not None or address.password is not None
                or address.query or address.fragment or address.path not in ('', '/') or not 1 <= (address.port or 443) <= 65535):
            parser.error("Use an HTTPS origin without a path")
        profile['url']=opts.origin.rstrip('/')
    if 'url' in profile:
        pairing = write_pair(root, profile)
        print("手机配对文件（仅限本人）", pairing, flush=True)
    print("电脑编辑页", opts.origin or url, "\n访问令牌文件", root / "token", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        if opts.lan:
            tls.shutdown()
            tls.server_close()


if __name__ == '__main__':
    main()
