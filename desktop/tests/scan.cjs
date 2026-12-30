// Optional end-to-end test with PairScanTest. The image is for an isolated virtual camera.
const {app,dialog,safeStorage}=require('electron')
const {once}=require('node:events')
const fs=require('node:fs'),path=require('node:path'),os=require('node:os')
const assert=require('node:assert/strict')
const {setTimeout:wait}=require('node:timers/promises')
const {request}=require('../app/transport.cjs')
const file=process.env.TEST_PAIR
const profile=JSON.parse(fs.readFileSync(file))
assert.match(profile.url,/^https:\/\/127\.0\.0\.1:\d+$/)
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'stillbrief-scan-'))
app.setPath('userData',dir)
dialog.showOpenDialog=async()=>({filePaths:[file]})
dialog.showMessageBox=async()=>({response:0})
safeStorage.encryptString=()=>Buffer.from('test')
const created=once(app,'browser-window-created')
require('../app/main.cjs')
async function run(){
 const [,win]=await created
 const wc=win.webContents
 await once(wc,'did-finish-load')
 const js=expr=>wc.executeJavaScript(expr,true)
 const click=key=>js("q('[data-do="+key+"]').click()")
 async function until(expr,limit=100){
   for(let i=0;i<limit;i++){
     if(await js(expr))return
     await wait(120)
   }
   throw Error('Timed out at '+expr)
 }
 await until("!!q('.lane')")
 await request(profile,'plans',{date:'2027-03-01',base:'',slots:[
   {id:'qr',project:'go',name:'学习',from:610,until:640,title:'扫码测试'}]})
 await click('settings')
 assert.ok(await js("q('[data-do=show-code]').hidden"))
 await click('pair')
 await until("origin && cloud==='计划已同步'")
 await click('show-code')
 await until("scan.open && !canvas.hidden")
 const first=await js("canvas.toDataURL()")
 await js("q('#scan button.softbtn').click()")
 await until("!canvas.hidden")
 assert.ok(first!==await js("canvas.toDataURL()"))
 await click('hide-code')
 await until("!scan.open && canvas.hidden && canvas.width===0")
 await click('show-code')
 await until("scan.open && !canvas.hidden")
 if(process.env.CAPTURE)fs.writeFileSync(path.join(process.env.CAPTURE,'desktop.png'),(await wc.capturePage()).toPNG())
 const png=await js(`(()=>{
   const c=document.createElement('canvas')
   c.width=1280;c.height=960
   const g=c.getContext('2d')
   g.fillStyle='white';g.fillRect(0,0,c.width,c.height)
   g.imageSmoothingEnabled=false
   // API 35 emulator, portrait back camera: imagefile samples the left 720 x 960.
   const side=canvas.width
   g.drawImage(canvas,360-side/2,480-side/2,side,side)
   return c.toDataURL()
 })()`)
 fs.writeFileSync(process.env.CAMERA_FILE,Buffer.from(png.split(',')[1],'base64'),{mode:0o600})
 console.log('Camera fixture ready')
 await until("canvas.hidden && scanNote.textContent.includes('已领取')",1030)
 console.log('Desktop: opened, refreshed, closed, issued again and confirmed receipt')
 app.exit(0)
}
run().catch(e=>{console.error(e);app.exit(1)})
