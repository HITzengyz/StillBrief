import json
import secrets
import tempfile
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection
from pathlib import Path

from server import Plans, make_server


class SyncTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.db = Plans(Path(folder.name))
        self.token = secrets.token_urlsafe(32)
        self.server = make_server('127.0.0.1', 0, self.db, self.token)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.slot = dict(id='s1', project='go', title='读论文', name='学习', **{'from':540}, until=600)
        self.row = dict(date='2026-12-30', base='', slots=[self.slot])

    def call(self, payload=None, auth=True, path='/api/plans'):
        conn = HTTPConnection(*self.server.server_address, timeout=3)
        headers = {'Content-Type': 'application/json'}
        if auth:
            headers['Authorization'] = 'Bearer '+self.token
        conn.request('GET' if payload is None else 'POST', path,
                     None if payload is None else json.dumps(payload), headers)
        r = conn.getresponse()
        body = r.read()
        conn.close()
        return r.status, json.loads(body) if path.startswith('/api/') else body

    def test_scan_invitation(self):
        from unittest.mock import patch
        self.server.profile = dict(url='https://plans.example.com', token=self.token)
        def manage(action='issue', auth=True, **extra):
            return self.call(dict(action=action, **extra), auth, '/api/pair')
        def claim(code):
            return self.call(dict(code=code), False, '/api/pair/claim')
        self.assertEqual(401, manage(auth=False)[0])
        legacy = manage()[1]
        self.assertEqual(120, legacy['ttl'])
        first = legacy['code']
        self.assertNotEqual(first, self.token)
        second = manage(ttl=600)[1]['code']
        self.assertEqual(410, claim(first)[0])
        manage('cancel', code=first)
        self.assertEqual(401, manage('status', auth=False, code=second)[0])
        self.assertEqual('waiting', manage('status', code=second)[1]['state'])
        self.assertEqual(410, claim(None)[0])
        self.assertEqual(410, claim('错误')[0])
        with ThreadPoolExecutor(2) as pool:
            replies = list(pool.map(claim, [second, second]))
        self.assertEqual([200,410], sorted(a for a,_ in replies))
        self.assertEqual(self.server.profile, dict(replies)[200])
        self.assertEqual('used', manage('status', code=second)[1]['state'])
        self.assertEqual(410, claim(second)[0])
        third = manage()[1]['code']
        manage('cancel', code=third)
        self.assertEqual(410, claim(third)[0])
        with patch('server.time.monotonic', return_value=100):
            invitation = manage(ttl=600)[1]
            self.assertEqual(600, invitation['ttl'])
            last = invitation['code']
        with patch('server.time.monotonic', return_value=699.99):
            self.assertEqual('waiting', manage('status', code=last)[1]['state'])
        with patch('server.time.monotonic', return_value=700):
            self.assertEqual(410, claim(last)[0])
        self.assertEqual({}, self.db.snapshot()['days'])

    def test_focus_ownership_and_expiry(self):
        def focus(data=None, auth=True):
            return self.call(data, auth, '/api/focus')
        self.assertEqual(401, focus(auth=False)[0])
        cmd = dict(base='', session='pc', state='running', minutes=35, edge=1700000000000)
        self.assertEqual(401, focus(cmd, False)[0])
        self.assertEqual(400, focus(dict(cmd, extra='unwanted'))[0])
        code, start = focus(cmd)
        self.assertEqual(200, code)
        self.assertEqual(409, focus(cmd)[0])
        cmd.update(base=start['rev'])
        self.assertEqual(409, focus(dict(cmd, session='mac'))[0])
        self.assertEqual(200, focus(dict(base=start['rev'], ack='applied'))[0])
        self.assertEqual('applied', focus(cmd)[1]['ack'])
        paused = focus(dict(cmd, state='paused'))[1]
        self.assertEqual(409, focus(dict(base=start['rev'], ack='busy'))[0])
        self.assertEqual('paused', paused['state'])
        from unittest.mock import patch
        with patch('server.time.time', return_value=9000000000):
            self.assertEqual('stopped', focus()[1]['state'])
        self.assertEqual('stopped', focus()[1]['state'])
        self.assertEqual({}, self.db.snapshot()['days'])

    def test_phone_waits_for_a_new_command(self):
        cmd = dict(base='', session='pc', state='running', minutes=35, edge=1700000000000)
        with ThreadPoolExecutor(max_workers=1) as executor:
            pending = executor.submit(self.db.focus, tag='""')
            code, state = self.call(cmd, path='/api/focus')
            self.assertEqual(200, code)
            self.assertEqual((code, state), pending.result(timeout=3))

    def test_scope(self):
        for route in ('/api/pair', '/api/plans'):
            self.assertEqual(401, self.call(auth=False, path=route)[0])
        self.assertEqual(401, self.call(self.row, auth=False)[0])
        self.assertEqual(404, self.call(path='/../token')[0])
        for path in ('/', '/app.js', '/style.css'):
            code, asset = self.call(path=path)
            self.assertEqual(200, code)
            self.assertNotIn(self.token.encode(), asset)

    def test_race_replay_and_delete(self):
        with ThreadPoolExecutor(2) as pool:
            results = list(pool.map(self.call, [self.row, dict(self.row,slots=[dict(self.slot,title='第二端')])]))
        self.assertEqual([200,409], sorted(a for a,_ in results))
        self.assertEqual(results[0][1],results[1][1])
        saved = results[0][1]
        self.assertEqual((200,saved),self.call(dict(self.row, slots=saved['slots'])))
        code, empty = self.call(dict(self.row,base=saved['rev'],slots=[]))
        self.assertEqual(200, code)
        self.assertEqual((409,empty),self.call(dict(self.row,base=saved['rev'])))
        self.assertEqual([], self.call()[1]['days'][self.row['date']]['slots'])

    def test_unchanged_response_and_invalidation(self):
        tag, data = self.db.read_since(None)
        conn = HTTPConnection(*self.server.server_address, timeout=3)
        conn.request("GET", "/api/plans", headers={"Authorization": "Bearer "+self.token, "If-None-Match": tag})
        response = conn.getresponse()
        self.assertEqual(304, response.status)
        self.assertEqual(b"", response.read())
        conn.close()
        self.call(self.row)
        self.assertNotEqual(tag, self.db.read_since(tag)[0])

    def test_bad_input_no_side_effects(self):
        for row in [dict(self.row,date='bad'), dict(self.row,review='private'), dict(self.row,slots=[self.slot]*2),
                    dict(self.row, slots=[dict(self.slot, until=1441)]),
                    dict(self.row,slots=[dict(self.slot, title='🧭'*33)]),
                    dict(self.row,slots=[dict(self.slot, until=True)]),
                    dict(self.row,slots=[self.slot,dict(self.slot,id='s2')])]:
            self.assertEqual(400, self.call(row)[0])
        self.assertFalse(self.call()[1]['days'])


if __name__ == '__main__':
    unittest.main()
