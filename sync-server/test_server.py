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

    def test_phone_start_desktop_pause_and_stale_writes(self):
        import time
        start = int(time.time() * 1000)-35000
        clock = dict(since=start, spans=[], left=900000, rounds=1, mode='SINGLE',
                     deadline=0, project='go', slot='s1')
        cmd = dict(base='', session='phone1', minutes=15, state='running', edge=start+900000, clock=clock)
        send = lambda c: self.call(c, path='/api/focus')
        status, first = send(cmd)
        self.assertEqual(200, status)
        self.assertEqual((200, first), send(cmd))
        self.assertEqual(409, send(dict(cmd, session='second'))[0])
        pause = dict(cmd, base=first['rev'], state='paused', edge=0,
                     clock=dict(clock, since=0, left=875000, spans=[[start,start+25000]]))
        status, paused = send(pause)
        self.assertEqual(200, status)
        self.assertEqual(409, send(cmd)[0])
        for invalid in (dict(clock, spans=[[start,start+20000],[start+10000,start+21000]]),
                        dict(clock, mode='replay'),dict(clock, title='private'),dict(clock, left=True),
                        dict(clock, mode='LOOP', rounds=1000), dict(clock, spans=[]),
                        dict(clock, spans=[[1, 367*86400000]])):
            self.assertEqual(400, send(dict(cmd, base=paused['rev'],clock=invalid))[0])
        resume = dict(cmd,base=paused['rev'],edge=start+905000,clock=dict(
            pause['clock'],since=start+30000))
        status, running = send(resume)
        self.assertEqual(200, status)
        self.assertEqual(409, send(dict(pause, state='stopped'))[0])
        stop = dict(pause,base=running['rev'],state='stopped',clock=dict(
            pause['clock'],spans=[[start,start+25000],[start+30000,start+35000]]))
        status, done = send(stop)
        self.assertEqual(200,status)
        self.assertEqual((200,done),send(stop))
        self.assertEqual(409,send(dict(cmd,base=done['rev']))[0])
        self.assertEqual(200,send(dict(cmd,session='new'))[0])
        self.assertEqual(409,send(stop)[0])
        self.assertEqual([done],self.call(path='/api/relay')[1]['history'])

    def test_shared_clock_deadline_and_restart(self):
        import time
        from unittest.mock import patch
        now = int(time.time()*1000)
        clock = dict(since=now, spans=[], left=60000, rounds=2, mode='LOOP',
                     deadline=now+100000, project='',slot='')
        cmd = dict(base='', session='auto', state='running', minutes=1, edge=now+60000, clock=clock)
        self.assertEqual(200,self.db.focus(cmd)[0])
        with patch('server.time.time',return_value=now/1000+500):
            restarted = Plans(self.db.path.parent)
            tag, snap = restarted.relay()
            self.assertEqual('stopped',snap['focus']['state'])
            self.assertEqual([[now,now+100000]],snap['history'][0]['clock']['spans'])
            self.assertEqual(now+100000, snap['history'][0]['closedAt'])
            self.assertEqual(tag,restarted.relay()[0])

    def test_fixed_appointments_survive_sync(self):
        day=dict(self.row,slots=[dict(self.slot,fixed=True)])
        self.assertEqual(200,self.call(day)[0])
        self.assertTrue(self.db.snapshot()['days'][day['date']]['slots'][0]['fixed'])
        self.assertEqual(400,self.call(dict(day,slots=[dict(self.slot,fixed="yes")]))[0])

    def test_suggested_slots_are_optional_and_never_create_plans(self):
        import time
        idea = dict(id='msg-meeting', title='组会', date='2027-01-01', start='15:00', end='')
        body = dict(id='demo', at=int(time.time()*1000), text='明天 15:00 组会，带上实验结果')
        for bad in [dict(idea, source=1), dict(idea, title='not shared'), dict(idea, start='27:00'),
                    dict(idea, end='14:00'), dict(idea, date='2027-02-29'), dict(idea,id='s1')]:
            self.assertEqual(400, self.call(dict(body, suggestions=[bad]), path='/api/briefs')[0])
        body.update(suggestions=[idea])
        self.assertEqual(200,self.call(body,path='/api/briefs')[0])
        self.assertEqual([body],self.call(path='/api/relay/desktop')[1]['briefs'])
        self.assertEqual({'days':{}},self.db.snapshot())

    def test_summary_privacy_expiration_and_retry(self):
        import time
        from unittest.mock import patch
        now = int(time.time()*1000)
        body = dict(id='batch1',at=now,text='明天 15:00 组会\n准备材料')
        for path in ('/api/briefs','/api/relay/desktop','/api/relay'):
            self.assertEqual(401,self.call(path=path,auth=False)[0])
        self.assertEqual(401,self.call(body,False,'/api/briefs')[0])
        send = lambda b:self.call(b, path='/api/briefs')
        for bad in (dict(body,text=' '),dict(body,text='a'*1201),dict(body,raw='private'),dict(body,at=True)):
            self.assertEqual(400,send(bad)[0])
        self.assertEqual((200,{'id':'batch1'}),send(body))
        self.assertEqual((200,{'id':'batch1'}),send(body))
        self.assertEqual(409,send(dict(body,text='不要覆盖'))[0])
        self.assertEqual({'briefs':[body]},self.call(path='/api/briefs')[1])
        self.assertNotIn('briefs',self.call(path='/api/relay')[1])
        self.assertEqual([body],self.call(path='/api/relay/desktop')[1]['briefs'])
        self.assertEqual({'days':{}},self.db.snapshot())
        with patch('server.time.time',return_value=now/1000+86401):
            self.assertEqual([],self.call(path='/api/briefs')[1]['briefs'])
            self.assertEqual((200,{'expired':True}),send(body))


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
