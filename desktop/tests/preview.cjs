// Sample data only, in a throwaway profile. Never open the user's own database.
const {app,BrowserWindow}=require('electron')
const {once}=require('node:events')
const fs=require('node:fs'),path=require('node:path'),os=require('node:os')
const {setTimeout:delay}=require('node:timers/promises')
const Book=require('../app/book.js')
const root=fs.mkdtempSync(path.join(os.tmpdir(),'stillbrief-preview-'))
app.setPath('userData',root)
const sample=Book.fresh()
const now=Date.now(),day=Book.index(now),date=Book.date(day)
const slot=(p,title,from,until)=>({id:Book.id(),project:Book.projects[p][0],name:Book.projects[p][1],title,from,until})
const plan=[slot(0,'核对实验结果',540,630),slot(1,'读论文 · 多模态检测',645,705),
  slot(4,'午休',720,780),slot(0,'整理实验记录',780,870),slot(1,'组会讨论',900,960),slot(2,'健身',1050,1110)]
sample.days[date]={slots:plan,dirty:true}
sample.logs[date]=[slot(0,'核对实验结果',553,639),slot(1,'读论文 · 多模态检测',652,700),slot(4,'午休',710,775)]
sample.queue=[{id:Book.id(),title:'修改论文插图',project:'thesis',duration:45},{id:Book.id(),title:'整理读书笔记',project:'go',duration:30}]
for(let i=-6;i<=6;i++){
 if(i===0)continue
 const k=Book.date(day+i)
 sample.days[k]={slots:[slot((Math.abs(i)+1)%2,i%2?'整理文献':'实验对照',540+(i%2)*30,630),slot(0,'修改论文',780,870),slot(2,'散步',960,1005)],dirty:true}
 if(i<0)sample.logs[k]=[slot(2,'健身',570,620),slot(3,'画画',855,875)]
}
sample.theme='light'
Book.start(sample,plan[3],now-24*60000)
fs.writeFileSync(path.join(root,'schedule.json'),JSON.stringify(sample))
const created=once(app,'browser-window-created')
require('../app/main.cjs')
async function capture(){
 const [,win]=await created
 const wc=win.webContents
 await once(wc,'did-finish-load')
 await delay(420)
 for(const name of ['day','week']){
   if(name==='week')await wc.executeJavaScript("action('week')")
   await wc.executeJavaScript("chart.scrollTop=8.35*prefs.spacing")
   await delay(800)
   const img=await wc.capturePage()
   fs.writeFileSync(path.join(process.env.CAPTURE,name+'-sample.png'),img.resize({width:1320}).toPNG())
 }
}
capture().then(()=>app.exit(0),err=>{console.error(err);app.exit(1)})
