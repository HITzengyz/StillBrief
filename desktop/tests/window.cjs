const {app,BrowserWindow,dialog,safeStorage}=require('electron')
const {once}=require('node:events')
const os=require('node:os'),fs=require('node:fs'),path=require('node:path')
const assert=require('node:assert/strict')
const {setTimeout:delay}=require('node:timers/promises')
const profile=process.env.TEST_PAIR
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'stillbrief-window-'))
app.setPath('userData',dir)
if(profile){
  assert.match(JSON.parse(fs.readFileSync(profile)).url,/^https:\/\/127\.0\.0\.1:/)
  dialog.showMessageBox=async()=>({response:0})
  dialog.showOpenDialog=async()=>({filePaths:[profile]})
  // The test profile is intentionally ephemeral and never touches the real keychain.
  safeStorage.encryptString=()=>Buffer.from('qa')
}
const created=once(app,'browser-window-created')
require('../app/main.cjs')
async function run(){
 const [,win]=await created
 const wc=win.webContents
 wc.on('console-message',event=>console.log(event.message))
 await once(wc,'did-finish-load')
 const js=s=>wc.executeJavaScript(s,true)
 const wait=async expr=>{
   for(let i=0;i<120;i++){
     if(await js(expr))return
     await delay(100)
   }
   throw Error('timed out: '+expr+' '+await js("document.querySelector('#feedback').textContent+' / '+document.querySelector('#message').textContent"))
 }
 const snap=async name=>{
   await delay(200)
   if(process.env.CAPTURE)fs.writeFileSync(path.join(process.env.CAPTURE,name+'.png'),(await wc.capturePage()).toPNG())
 }
 const click=key=>js("document.querySelector('[data-do="+key+"]').click()")
 await wait("document.querySelectorAll('.lane').length===2")
 await snap('empty')
 for(const [title,a,b] of [['整理实验记录','09:15','10:45'],['核对会议时间','14:00','15:30']]){
   await click('add')
   await js("fields.subject.value='"+title+"';fields.begin.value='"+a+"';fields.finish.value='"+b+"';true")
   await click('save')
 }
 assert.equal(await js("q('.lane').querySelectorAll('button').length"),2)
 // Use real pointer events to draw an interval and move one existing block.
 await js("chart.scrollTop=8*prefs.spacing-15")
 const drag=async(from,to)=>{
   const {x,y,z}=await js("(()=>{const r=q('.lane').getBoundingClientRect();return {x:Math.round(r.left+60),y:Math.round(r.top+"+from+"*prefs.spacing),z:Math.round(r.top+"+to+"*prefs.spacing)}})()")
   wc.sendInputEvent({type:'mouseDown',button:'left',x,y,clickCount:1})
   await delay(60)
   wc.sendInputEvent({type:'mouseMove',x,y:z,modifiers:['leftButton']})
   await delay(80)
   wc.sendInputEvent({type:'mouseUp',button:'left',x,y:z,clickCount:1})
   await delay(130)
 }
 await drag(11.5,12.5)
 assert.equal(await js("fields.begin.value+' / '+fields.finish.value"),'11:30 / 12:30')
 await js("fields.subject.value='午休';fields.group.value='rest';true")
 await click('save')
 await drag(12,12.25)
 assert.equal(await js("list(day,0).find(s=>s.title==='午休').from"),705)
 await click('week')
 assert.equal(await js("document.querySelectorAll('.lane').length"),7)
 await snap('week')
 await click('day')
 await click('queue')
 await js("fields.subject.value='整理下周安排';true")
 await click('save')
 assert.equal(await js('prefs.queue.length'),1)
 await click('settings')
 await js("q('#link').click()")
 assert.equal(await js('prefs.link'),false)
 await js("q('#link').click()")
 if(profile){
   await click('pair')
   await wait("origin&&cloud==='计划已同步'")
 }
 await snap('settings')
 await js("config.close();chart.scrollTop=8*prefs.spacing-15;true")
 await snap('day')
 await js("document.querySelector('.block').click()")
 await click('start')
 await wait('!!prefs.timer')
 await snap('focus')
 if(profile) await wait("linkStatus==='手机已响应'")
 await delay(300)
 await click('pause')
 await wait('prefs.timer.since===null')
 if(profile)await wait("linkStatus==='手机已响应'")
 await click('compact')
 await wait('zoom')
 await snap('mini')
 await click('compact')
 await wait('!zoom')
 await click('pause')
 await wait('prefs.timer.since!==null')
 if(profile)await wait("linkStatus==='手机已响应'")
 await delay(450)
 await click('stop')
 await wait('!prefs.timer')
 if(profile)await wait("!prefs.outbox.length")
 await delay(450)
 const data=JSON.parse(fs.readFileSync(path.join(dir,'schedule.json')))
 assert.equal(data.queue.length,1)
 assert.equal(data.timer,null)
 assert.ok(Object.values(data.logs).flat().length>0)
 assert.equal(data.link,true)
 wc.reload()
 await once(wc,'did-finish-load')
 await wait("document.querySelector('.lane').querySelectorAll('.block').length===3")
 console.log('OK: day, week, queue, settings, start, pause, mini, resume, stop, persistence',profile?'with phone':'offline')
}
run().then(()=>app.exit(0),err=>{console.error(err);app.exit(1)})
