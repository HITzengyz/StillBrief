// Run from the monorepo. All data and TLS material stay in a disposable loopback fixture.
const {test} = require('node:test')
const assert = require('node:assert/strict')
const {spawn} = require('node:child_process')
const {once} = require('node:events')
const fs = require('node:fs')
const net = require('node:net')
const os = require('node:os')
const path = require('node:path')
const {setTimeout: delay} = require('node:timers/promises')
const {profileOf, request} = require('../app/transport.cjs')

const {Invite,parseLink,claim}=require('../app/invite.cjs')

test('pair links accept only a single HTTPS origin, code and optional fingerprint',()=>{
  const data={url:'https://plans.example.com',code:'x'.repeat(43)}
  const format=obj=>'stillbrief://pair#'+Buffer.from(JSON.stringify(obj)).toString('base64url')
  assert.deepEqual(parseLink(format(data)),data)
  for(const bad of [{token:'x'},{sha256:'bad'},{code:'short'},{url:'https://host/path'},
                    {url:'http://host'},{url:'https://a@host'},{url:'https://host:0'}]){
    assert.throws(()=>parseLink(format({...data,...bad})))
  }
  assert.throws(()=>parseLink(format(data).replace('pair#','pair?')))
})

test('IP pairing, authenticated plan updates, focus and restart', {timeout: 30000}, async t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'stillbrief-sync-'))
  const server = path.join(__dirname, '../../sync-server/serve.py')
  const probe = net.createServer().listen(0, '127.0.0.1')
  await once(probe, 'listening')
  const port = String(probe.address().port)
  await new Promise(resolve => probe.close(resolve))
  let processHandle
  const stop = async () => {
    if (!processHandle || processHandle.exitCode !== null || processHandle.signalCode) return
    const closed = once(processHandle, 'close')
    processHandle.kill()
    await closed
  }
  t.after(async () => {
    await stop()
    fs.rmSync(dir, {recursive: true, force: true})
  })
  async function start() {
    processHandle = spawn(process.env.PYTHON || 'python3',
      ['-B', server, '--ip', '127.0.0.1', '--data', dir, '--port', port],
      {stdio: ['ignore','pipe','inherit']})
    await once(processHandle, 'spawn')
    let ready = false
    processHandle.stdout.on('data', data => {if (data.toString().includes('StillBrief ready')) ready=true})
    for(let i=0;i<100 && !ready && processHandle.exitCode===null;i++) await delay(80)
    assert.ok(ready, 'IP server did not start')
  }
  await start()
  const p = profileOf(fs.readFileSync(path.join(dir, 'StillBrief-pair.json')))
  assert.equal(p.url, 'https://127.0.0.1:'+port)
  await assert.rejects(request({...p, token:'x'.repeat(43)}, 'plans'), /配对已失效/)
  const invite = new Invite()
  let text
  const clipboard = {writeText:value=>{text=value}}
  const issuedAt=Date.now()
  const {expires}=await invite.open(p)
  assert.ok(expires>=issuedAt+600000 && expires<=Date.now()+600000)
  assert.ok(invite.copy(clipboard))
  const old=parseLink(text)
  assert.equal(old.token,undefined)
  await invite.open(p)
  await assert.rejects(claim(old), /失效/)
  assert.ok(invite.copy(clipboard))
  invite.hide()
  const ticket=parseLink(text)
  assert.equal(await invite.status(),'waiting')
  await assert.rejects(claim({...ticket,sha256:'0'.repeat(64)}), /证书不匹配/)
  const paired=await claim(ticket)
  assert.equal(await invite.status(),'used')
  await assert.rejects(claim(ticket), /失效/)
  assert.equal((await request(paired,'plans')).status,200)
  const first = await request(p, 'plans')
  assert.equal((await request(p, 'plans', null, first.tag)).status, 304)
  const day = {date:'2027-03-01',base:'',slots:[
    {id:'a',project:'go',from:540,until:600,title:'阅读',name:'学习'}]}
  const saved = await request(p, 'plans', day)
  assert.equal(saved.status, 200)
  assert.equal((await request(p, 'plans', {...day,slots:[]})).status, 409)
  assert.equal((await request(p, 'focus')).data.state, 'stopped')
  await stop()
  await start()
  assert.deepEqual((await request(paired, 'plans')).data.days[day.date], saved.data)
})
