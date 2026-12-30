const root=document.getElementById('sbdesk26');
const q=s=>root.querySelector(s), frame=q('.frame'),chart=q('.chart'),form=q('form');
const glyphs={
  rail:'<rect x="3" y="4" width="18" height="16" rx="3"/><path d="M9 4v16"/>',
  cloud:'<path d="M8 18H6a4.5 4.5 0 0 1-.2-9A7 7 0 0 1 19 10a4 4 0 0 1-1 8h-1M9 15l2.5 2.5 5-5"/>',
  left:'<path d="m15 6-6 6 6 6"/>',right:'<path d="m9 6 6 6-6 6"/>',plus:'<path d="M12 4v16M4 12h16"/>',
  x:'<path d="m6 6 12 12m0-12L6 18"/>',pause:'<path stroke-width="3.4" d="M8 6v12M16 6v12"/>',
  play:'<path d="m7 5 11 7-11 7z" fill="currentColor"/>',stop:'<rect x="6" y="6" width="12" height="12" rx="2" fill="currentColor"/>',
  mini:'<rect x="3" y="4" width="18" height="16" rx="3"/><rect x="12" y="11" width="9" height="9" rx="2" fill="currentColor"/>',
  focus:'<path d="M9 3h6M12 3v3m6 2 2-2M12 10v4l3 1"/><circle cx="12" cy="14" r="8"/>',
  cal:'<rect x="3" y="5" width="18" height="16" rx="3"/><path d="M7 3v4m10-4v4M3 10h18"/>',
  clock:'<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  grip:'<path stroke-width="3" d="M8 5h.1M8 12h.1M8 19h.1M16 5h.1M16 12h.1M16 19h.1"/>'
};
function svg(name){return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" stroke-width="1.7" aria-hidden="true">'+glyphs[name]+'</svg>'}
root.querySelectorAll('[data-icon]').forEach(el=>el.innerHTML=svg(el.dataset.icon));
const colors=['blue','green','purple','amber'], weekdays='一二三四五六日',dayMs=86400000;
const clock=n=>String(Math.floor(n/60)).padStart(2,'0')+':'+String(Math.floor(n%60)).padStart(2,'0');
const minute=s=>Number(s.slice(0,2))*60+Number(s.slice(3,5));
function dur(n){
 if(n>0 && n<1)return '不足 1 分钟'
 n=Math.floor(n)
 return n>=60?Math.floor(n/60)+'h'+(n%60?' '+n%60+'m':''):n+'m'
}
const vars=c=>'--bar:var(--'+c+'bar);--fg:var(--'+c+');--tint:var(--'+c+'bg)';
function elem(tag,cl,text){const node=document.createElement(tag);if(cl)node.className=cl;if(text!==undefined)node.textContent=text;return node}
function button(cl,text,label){const node=elem('button',cl,text);node.type='button';if(label)node.setAttribute('aria-label',label);return node}
function marker(parent,offset,cls,txt){const el=elem('span',cls,txt);el.style.top=offset+'%';parent.append(el);return el}
const bridge=window.desktop, config=q('.config'),fields=form.elements
const dt=d=>new Date(d*dayMs), idx=d=>Math.round(d/dayMs), wd=d=>(dt(d).getUTCDay()+6)%7
const md=d=>(dt(d).getUTCMonth()+1)+'月'+dt(d).getUTCDate()+'日'
const today=()=>Book.index(Date.now()), nowMin=()=>Book.minute(Date.now())
const start=0,end=1440
let day=today(),month=day,week=false,zoom=false,drag=null,draft=null,ignoreClick=false
let prefs,origin,entries=[],projectMap,linkStatus='',cloud='',lastMinute=0
let messageTimer
function toast(text){
 clearTimeout(messageTimer)
 q('#message').textContent=text
 q('#message').hidden=false
 messageTimer=setTimeout(()=>q('#message').hidden=true,3500)
}
function persist(){
 if(!bridge.save(prefs)) {
   q('#message').hidden=false
   q('#message').textContent='本地保存失败，请检查磁盘空间'
   clearTimeout(messageTimer)
   return false
 }
 return true
}
function list(d,type){
 const key=Book.date(d)
 return type?prefs.logs[key]||[]:prefs.days[key]?.slots||[]
}
function row(d,type,slot,live=false){
 const {id,project,name,title,from:a,until:b}=slot
 const c=projectMap.get(project)?.[2]||'amber'
 return {d,type,a,b,id,project,name,title:title||name,c,live}
}
function reload(){
 projectMap=new Map(Book.projects.map(p=>[p[0],p]))
 for(const {slots} of Object.values(prefs.days))
   for(const s of slots) if(!projectMap.has(s.project)) projectMap.set(s.project,[s.project,s.name,'amber'])
 entries=[]
 const first=week?day-wd(day):day
 for(let d=first;d<first+(week?7:1);d++) for(const type of [0,1])
   entries.push(...list(d,type).map(s=>row(d,type,s)))
 const t=prefs.timer
 if(t?.since!=null) {
   for(const {d,slot} of Book.parts(t,Date.now())) entries.push(row(d,1,slot,true))
   if(!entries.some(o=>o.live&&o.d===today())) entries.push(row(today(),1,{...t,id:'live',from:nowMin(),until:nowMin()},true))
 }
}
function weekly(){
 const dates=Array.from({length:7},(_,i)=>day-wd(day)+i)
 const logs=dates.map(d=>list(d,1).slice())
 for(const {d,slot} of Book.parts(prefs.timer,Date.now())) logs[dates.indexOf(d)]?.push(slot)
 const gym=logs.filter(list=>list.some(s=>s.project==='gym')).length
 const paint=logs.flat().filter(s=>s.project==='paint').reduce((n,s)=>n+s.until-s.from,0)
 const labels=root.querySelectorAll('.goal span:last-child'), bars=root.querySelectorAll('.track i')
 labels[0].textContent=gym+' / 3 天'
 labels[1].textContent=paint+' / 120 分钟'
 bars[0].style.width=Math.min(100,gym*100/3)+'%'
 bars[1].style.width=Math.min(100,paint*100/120)+'%'
}
function sidebar(){
 const m=dt(month),first=idx(new Date(Date.UTC(m.getUTCFullYear(),m.getUTCMonth(),1)));
 const after=idx(new Date(Date.UTC(m.getUTCFullYear(),m.getUTCMonth()+1,1)));
 q('.monthname').textContent=m.getUTCFullYear()+' 年 '+(m.getUTCMonth()+1)+' 月';
 const dates=q('.dates');dates.replaceChildren();
 for(const w of weekdays)dates.append(elem('span','',w));
 for(let n=first-wd(first);n<after+(7-wd(after))%7;n++){
   const b=button((n<first||n>=after?'off ':'')+(n===today()?'tod':''),dt(n).getUTCDate(),md(n));b.dataset.pick=n;b.setAttribute('aria-pressed',n===day);dates.append(b);
 }
 const list=q('.queue');list.replaceChildren();
 prefs.queue.forEach(({title,duration:n,project},i)=>{
   const c=projectMap.get(project)?.[2]||'amber';
   const b=button('queued');b.dataset.todo=i;b.draggable=true;b.style.cssText=vars(c);
   b.innerHTML=svg('grip')+'<i class="dot"></i>';b.append(elem('span','',title),elem('small','',n+'m'));list.append(b);
 });
 q('.queuedcount').textContent=list.children.length;
 if(!list.children.length)list.append(elem('div','empty','点 ＋ 记下待办，拖到日历安排'));
 weekly();q('.goals').hidden=!prefs.goals;
}
const percent=m=>(m-start)/(end-start)*100;
function fillGrid(){
 chart.replaceChildren();chart.classList.toggle('week',week);chart.style.setProperty('--cols',week?7:2);
 const cols=Array.from({length:week?7:2},(_,i)=>({d:week?day-wd(day)+i:day,type:week?0:i}));
 const data=cols.map(col=>entries.filter(e=>e.d===col.d&&e.type===col.type));
 chart.style.setProperty('--hours',(end-start)/60);
 chart.append(elem('div','tz','GMT+8'));
 cols.forEach(({d,type},i)=>{
   const head=elem('div','colhead');
   if(week){
     const b=button(d===today()?'current':'',weekdays[wd(d)],md(d));b.append(elem('strong','',dt(d).getUTCDate()));b.dataset.pick=d;head.append(b);
   }else{
     const icon=elem('span','tiny');icon.innerHTML=svg(type?'clock':'cal');
     head.append(icon,elem('span','',type?'实际':'计划'),elem('small','',dur(data[i].reduce((n,e)=>n+e.b-e.a,0))));
   }
   chart.append(head);
 });
 const axis=elem('div','axis');chart.append(axis);
 for(let t=start;t<end;t+=60)marker(axis,percent(t),'',clock(t));
 if(cols.some(c=>c.d===today()))marker(axis,percent(nowMin()),"now",clock(nowMin()));
 cols.forEach(({d,type},i)=>{
   const lane=elem('div','lane'+(week&&d===today()?' here':''));lane.dataset.day=d;lane.dataset.type=type;
   chart.append(lane);
   for(const e of data[i]){
     const n=e.b-e.a,run=e.live,brief=n<45;
     const b=button('block'+(type?' actual':'')+(brief?' brief':'')+(run?' running':''),undefined,e.title+' '+clock(e.a)+'–'+clock(e.b));
     b.dataset.id=entries.indexOf(e);b.style.cssText=vars(e.c)+';top:calc('+percent(e.a)+'% + 1px);height:calc('+(n/(end-start)*100)+'% - 2px)';
     const name=elem('b','',e.title);
     if(run)name.prepend(elem('i','live'));
     b.append(name);
     if(!brief||!week)b.append(elem('small','',run?'计时中':brief?dur(n):week?clock(e.a):clock(e.a)+' – '+clock(e.b)));
     if(!run&&n>=30)b.append(elem('span','resize up'),elem('span','resize down'));
     if(n<15)b.style.minHeight='17px';b.title=b.getAttribute('aria-label');lane.append(b);
   }
   if(!week&&!data[i].length)marker(lane,percent(Math.min(1390,d===today()?nowMin()+60:570)),'note',type?'开始专注后，这里会记下实际用时':'拖出一个时间段，安排这一天');
   if(d===today())marker(lane,percent(nowMin()),'hair'+(week||!i?' bead':''));
 });
}
let trayKey=''
function tick() {
 const t=prefs.timer, now=Date.now(), running=t?.since!=null
 const ms=t?Book.activeTime(t,now):0, interval=(t?.minutes||prefs.period)*60000
 const remaining=Math.ceil((interval-ms%interval)/1000)
 const time=clock(remaining)
 q('.time').textContent=time
 q('.countlabel small').textContent=t?'循环 · 第 '+(Math.floor(ms/interval)+1)+' 轮':'自动循环'
 q('.countlabel b').textContent=t?(running?'下次检查':'已暂停'):'检查间隔'
 const current=list(today(),0).find(s=>s.from<=nowMin()&&nowMin()<s.until)
 const title=t?.title||current?.title||current?.name||'自由专注'
 q('.focusname').textContent=title
 const detail=t?'已记录 '+Math.floor(ms/60000)+' 分钟':current?'当前计划':'开始后记录实际用时'
 q('.elapsed').textContent=detail+(origin&&prefs.link&&linkStatus?' · '+linkStatus:'')
 const state=t?(running?'running':'paused'):'idle'
 const key=state+title+(running?time:'')
 if(trayKey!==key){
   trayKey=key
   bridge.status({title,count:t?time:'',state})
   const play=q('[data-do=pause]')
   play.innerHTML=svg(running?'pause':'play')
   play.title=running?'暂停':t?'继续':'开始'
   play.setAttribute('aria-label',play.title)
   q('[data-do=stop]').hidden=!t
 }
}
function draw(scroll=false){
 reload()
 frame.classList.toggle('compact',zoom)
 frame.style.setProperty('--hr',prefs.spacing+'px')
 q('.dayname').textContent=week?md(day-wd(day))+' – '+md(day-wd(day)+6):md(day)+'  周'+weekdays[wd(day)]
 q('[data-do=day]').setAttribute('aria-pressed',!week)
 q('[data-do=week]').setAttribute('aria-pressed',week)
 q('[data-do=compact]').innerHTML=svg(zoom?'rail':'mini')
 const old=chart.scrollTop
 sidebar();fillGrid();tick();status()
 if(!zoom){
   const target=day===today()?Math.max(0,nowMin()-155):(entries[0]?.a??540)-60
   chart.scrollTop=scroll?Math.max(0,target*prefs.spacing/60):old
 }
}
function close(){scan.close();draft=null;form.hidden=true;if(config.open) config.close()}
function select(d){day=d;month=d;frame.classList.remove('showrail');close();draw(true)}
function overlaps(o){
 return list(o.d,o.type).some(s=>s.id!==o.id&&s.from<o.b&&s.until>o.a) ||
   (o.type===1 && o.d===today() && o.b>(Date.now()+28800000-today()*dayMs)/60000)
}
function nextFree(d) {
 let a=d===today()?Math.ceil(nowMin()/15)*15:540
 for(let i=0;i<96;i++,a+=15) {
   if(a>=end) a=0
   const o={d,a,b:Math.min(a+60,end),type:0}
   if(!overlaps(o))return o
 }
 return {d,a:540,b:600,type:0}
}
function edit(o) {
 if(o.live) return toast('请使用底部控制暂停或结束专注')
 const pending=o.type===2
 draft={...o}
 form.hidden=false
 q('.edtitle').textContent=pending?'待安排事项':md(o.d)+(o.type?' · 实际记录':' · 计划')
 fields.subject.value=o.title||''
 fields.group.replaceChildren()
 for(const [id,name] of projectMap.values()) fields.group.add(new Option(name,id))
 fields.group.value=o.project||'thesis'
 q('#length').hidden=!pending
 q('#times').hidden=pending
 fields.begin.required=fields.finish.required=!pending
 fields.duration.required=pending
 fields.duration.value=o.duration||45
 fields.begin.value=clock(o.a||0);fields.finish.value=clock(Math.ceil(o.b||0)%1440)
 q('.remove').hidden=!o.id
 q('.startplan').hidden=!o.id||!!prefs.timer||o.type!==0
 q('.err').textContent=''
 fields.subject.focus()
}
function fail(text){
 if(form.hidden) toast(text)
 else q('.err').textContent=text
 return false
}
function updateList(d,type,items){
 const key=Book.date(d)
 items.sort((s,t)=>s.from-t.from)
 if(type) prefs.logs[key]=items
 else Book.edit(prefs,key,items)
}
function commit(o,remove=false){
 const id=o.id||Book.id()
 if(o.type===2){
   prefs.queue=prefs.queue.filter(t=>t.id!==id)
   if(!remove)prefs.queue.push({id,title:o.title,duration:o.duration,project:o.project})
 }else{
   if(!remove){
     if(!o.title.trim())return fail('请输入事项')
     if(!(0<=o.a&&o.a<o.b&&o.b<=1440)) return fail('结束时间要晚于开始时间，00:00 表示当天结束')
     if(overlaps(o))return fail(o.type&&o.d===today()&&o.b>(Date.now()+28800000-today()*dayMs)/60000?'实际用时不能晚于现在':'这段时间已有安排')
     if(o.type && (o.d>today()||entries.some(e=>e.live&&e.d===o.d&&e.a<o.b&&o.a<e.b)))return fail('请选已过去且未在计时的时段')
   }
   const original=o.originalDay??o.d
   const items=list(o.d,o.type).filter(s=>s.id!==id)
   if(!remove){
     if(!o.type&&items.length>=96)return fail('当天最多安排 96 段')
     items.push({id,project:o.project,name:o.name,title:o.title,from:o.a,until:o.b})
   }
   if(original!==o.d)updateList(original,o.type,list(original,o.type).filter(s=>s.id!==id))
   updateList(o.d,o.type,items)
   if(o.todo)prefs.queue=prefs.queue.filter(t=>t.id!==o.todo)
 }
 close();persist();draw()
 if(o.type===0) syncSoon()
 return true
}
function saveDraft(){
 if(!form.reportValidity())return
 const project=fields.group.value,title=fields.subject.value.trim()
 if(!title)return fail('请输入事项')
 const o={...draft,project,name:projectMap.get(project)[1],title,duration:+fields.duration.value}
 o.a=minute(fields.begin.value);o.b=minute(fields.finish.value)||1440
 if(o.type===1&&o.id){
   if(o.a===Math.floor(draft.a))o.a=draft.a
   if(o.b===Math.ceil(draft.b))o.b=draft.b
 }
 return commit(o)
}
function task(i,d,pos){
 const t=prefs.queue[i], a=Math.min(pos,1440-t.duration)
 return {d,a,b:a+t.duration,project:t.project,name:projectMap.get(t.project)[1],title:t.title,type:0,todo:t.id}
}
function timerChange(key,o){
 const t=prefs.timer, now=Date.now()
 if(key==='stop'&&!t) return
 if(!t) {
   const slot=o||list(today(),0).find(s=>s.from<=nowMin()&&nowMin()<s.until)||{name:'专注工作',project:'thesis',title:'自由专注'}
   Book.start(prefs,{...slot,title:slot.title||slot.name},now)
 }else if(key==='stop'||t.since!==null) Book.suspend(prefs,now,key==='stop')
 else t.since=now
 if(origin && prefs.link) link(prefs.timer||t,!prefs.timer)
 close();persist();draw()
}
form.addEventListener('submit',e=>{e.preventDefault();saveDraft()})
async function quitting(){
 if(prefs.timer)timerChange('stop')
 const deadline=Date.now()+2300
 while((exchanging||prefs.outbox?.length)&&Date.now()<deadline){
   await new Promise(r=>setTimeout(r,80))
   if(!exchanging&&prefs.outbox?.length)focusSync()
 }
 bridge.quitReady()
}
function action(key){
 if(key==='quit')return quitting()
 if(zoom&&['settings','add','today','open-link'].includes(key))return compact().then(()=>action(key))
 switch(key){
   case 'close':close();break
   case 'week':case 'day':week=key==='week';close();draw();break
   case 'today':select(today());break
   case 'prev':case 'next':select(day+(week?7:1)*(key==='prev'?-1:1));break
   case 'nextmonth':case 'prevmonth':{
     const m=dt(month);m.setUTCDate(1);m.setUTCMonth(m.getUTCMonth()+(key==='prevmonth'?-1:1));month=idx(m);sidebar();break
   }
   case 'side':frame.classList.toggle(root.clientWidth<=810?'showrail':'noside');break
   case 'queue':edit({type:2});break
   case 'add':edit(nextFree(day));break
   case 'save':saveDraft();break
   case 'remove':commit(draft,true);break
   case 'start':{const o={...draft,title:fields.subject.value.trim(),project:fields.group.value,name:projectMap.get(fields.group.value)[1]}
     const unchanged=o.title===draft.title && o.project===draft.project && fields.begin.value===clock(o.a) && fields.finish.value===clock(o.b%1440)
     if(unchanged||saveDraft())timerChange('start',o);break}
   case 'stop':case 'pause':timerChange(key);break
   case 'compact':compact();break
   case 'settings':openSettings();break
   case 'open-link':
     if(origin)return toast('已连接服务器，请先断开配对')
     if(!form.hidden)return toast('请先完成编辑，再打开配对链接')
     if(!config.open)openSettings()
     pair(key);break
   case 'pair':case 'paste-link':case 'unpair':pair(key);break
   case 'copy-link':copyLink();break
   case 'show-code':showCode();break
   case 'hide-code':if(scan.open)scan.close();break
   case 'sync':case 'wake':syncNow();focusSync();break
 }
}
async function compact(){
 close()
 const next=await bridge.compact(!zoom)
 if(next===zoom)return toast('请先退出全屏模式')
 zoom=next;draw(!zoom)
}
root.addEventListener('click',ev=>{
 const b=ev.target.closest('button')
 if(!b||ignoreClick)return
 if(b.dataset.do)action(b.dataset.do)
 else if(b.dataset.pick!==undefined){week=false;select(+b.dataset.pick)}
 else if(b.dataset.id!==undefined)edit(entries[+b.dataset.id])
 else if(b.dataset.todo!==undefined)edit({...prefs.queue[+b.dataset.todo],type:2})
})
window.addEventListener('keydown',ev=>{
 if(scan.open)return
 if(ev.key==='Escape'){if(zoom)compact();else close();return}
 if(!form.hidden||config.open||zoom||ev.metaKey||ev.ctrlKey||ev.altKey)return
 const key={ArrowLeft:'prev',ArrowRight:'next',t:'today',w:'week',d:'day',n:'add'}[ev.key]
 if(key){ev.preventDefault();action(key)}
})
function point(y,lane){const r=lane.getBoundingClientRect();return Math.max(start,Math.min(end-15,Math.round((start+(y-r.top)/r.height*(end-start))/15)*15))}
function hint(lane,o){
 q('.ghost')?.remove();
 const ghost=marker(lane,percent(o.a),'ghost',clock(o.a)+'–'+clock(o.b));
 ghost.style.height=(o.b-o.a)*100/(end-start)+'%';if(overlaps(o))ghost.style.color='var(--now)';
}
chart.addEventListener('pointerdown',ev=>{
 const lane=ev.target.closest('.lane');if(!lane||ev.button!==0)return;
 close();ignoreClick=false;
 const b=ev.target.closest('.block'),a=point(ev.clientY,lane);
 const orig=b?entries[+b.dataset.id]:null;
 if(orig?.live)return;
 const mode=ev.target.classList.contains('up')?'up':ev.target.classList.contains('down')?'down':orig?'move':'create';
 drag={x:ev.clientX,y:ev.clientY,lane,a,orig,mode,pointer:ev.pointerId};
 if(ev.pointerType!=='touch'){ev.preventDefault();(b||lane).setPointerCapture(ev.pointerId)}
});
window.addEventListener('pointermove',ev=>{
 if(!drag||drag.pointer!==ev.pointerId||(!drag.next&&Math.hypot(ev.clientX-drag.x,ev.clientY-drag.y)<5))return;
 const {a,orig,mode}=drag;
 const target=document.elementFromPoint(ev.clientX,ev.clientY)?.closest('.lane');
 const lane=week&&mode==='move'&&target&&chart.contains(target)?target:drag.lane;
 const d=+lane.dataset.day,m=point(ev.clientY,lane),delta=Math.round((ev.clientY-drag.y)*60/prefs.spacing/15)*15;
 let o;
 if(!orig)o={a:Math.min(a,m),b:Math.max(a+15,m),d,type:+lane.dataset.type,c:'blue'};
 else{
  o={...orig,d,originalDay:orig.d};
  if(mode==='up')o.a=Math.min(orig.b-15,Math.max(start,orig.a+delta));
  if(mode==='down')o.b=Math.min(end,Math.max(orig.a+15,orig.b+delta));
  if(mode==='move'){o.a=Math.max(start,Math.min(end-orig.b+orig.a,orig.a+delta));o.b=o.a+orig.b-orig.a}
 }
 drag.next=o;hint(lane,o);
});
window.addEventListener('pointerup',ev=>{
 if(!drag||drag.pointer!==ev.pointerId)return;
 const {lane,a,orig,next}=drag;drag=null;q('.ghost')?.remove();
 if(next){ignoreClick=true;setTimeout(()=>ignoreClick=false,50);if(orig)commit(next);else edit(next)}
 else if(!orig)edit({d:+lane.dataset.day,a,b:Math.min(a+60,end),type:+lane.dataset.type,c:'blue'});
});
window.addEventListener('pointercancel',()=>{drag=null;q('.ghost')?.remove()});
let moving=null;
q('.queue').addEventListener('dragstart',ev=>{const n=ev.target.closest('[data-todo]');if(n){moving=+n.dataset.todo;ev.dataTransfer.setData('text/plain',prefs.queue[moving].title);ev.dataTransfer.effectAllowed='copy'}});
chart.addEventListener('dragover',ev=>{
 const l=ev.target.closest('.lane');if(moving===null||!l||+l.dataset.type)return;
 ev.preventDefault();hint(l,task(moving,+l.dataset.day,point(ev.clientY,l)));
});
chart.addEventListener('drop',ev=>{
 const l=ev.target.closest('.lane');if(moving===null||!l||+l.dataset.type)return;
 ev.preventDefault();const item=task(moving,+l.dataset.day,point(ev.clientY,l));moving=null;q('.ghost')?.remove();commit(item);
});
root.addEventListener('dragend',()=>{moving=null;q('.ghost')?.remove()});
let syncing=false, nextSync, tag, exchanging=false, pairing=false
function conflicts(){
 return Object.entries(prefs.days).filter(([,v])=>v.conflict)
}
function status(){
 const n=conflicts().length
 q('#sync').textContent=n?n+' 天计划冲突':cloud||(origin?'正在同步':'仅存本机')
 q('#sync').classList.toggle('problem',!!n||cloud.includes('失败'))
 if(config.open){
   q('#feedback').textContent=[cloud,linkStatus].filter(Boolean).join(' · ')
   q('[data-do=paste-link]').hidden=q('[data-do=pair]').hidden=!!origin
   q('[data-do=show-code]').hidden=q('[data-do=unpair]').hidden=q('[data-do=sync]').hidden=!origin
   q('#help').textContent=origin?origin+' · 日程自动同步。开启联动后，手机会跟随电脑开始、暂停和结束专注。':
     '从已连接的设备复制配对链接。首台设备请导入 StillBrief-pair.json。'
 }
}
function showConflicts(){
 const panel=q('#conflicts')
 panel.replaceChildren()
 const describe=slots=>slots.map(s=>clock(s.from)+'–'+clock(s.until)+' '+(s.title||s.name)).join('、')||'空'
 for(const [key,local] of conflicts()){
   panel.append(elem('hr'),elem('strong','',key+' · 两端都改过'))
   for(const server of [false,true]){
     const remote=local.conflict
     const choice=button('softbtn',server?'使用服务器版本':'保留本机版本')
     panel.append(elem('p','',describe(server?remote.slots:local.slots)),choice)
     choice.onclick=()=>{
       if(prefs.days[key].conflict?.rev!==remote.rev) return showConflicts()
       Book.resolve(prefs,key,server)
       persist();draw();showConflicts();syncSoon()
     }
   }
 }
}
const scan=q('#scan'), canvas=q('#scan canvas'), scanNote=q('#scan-note'), scanTime=q('#scan-time')
const copyButton=q('[data-do=copy-link]')
let generation=0, countdown, copyTimer
async function copyLink(){
 const turn=generation
 clearTimeout(copyTimer)
 const ok=await bridge.copyLink().catch(()=>false)
 if(turn!==generation)return
 copyButton.textContent=ok?'已复制':'复制失败，请重试'
 copyTimer=setTimeout(()=>copyButton.textContent='复制配对链接',2500)
}
function clearCode(message){
 generation++
 clearInterval(countdown)
 clearTimeout(copyTimer)
 copyButton.disabled=true
 copyButton.textContent='复制配对链接'
 canvas.width=0
 canvas.hidden=true
 scanNote.hidden=false
 scanNote.textContent=message
 scanTime.textContent=''
 q('#scan button.softbtn').disabled=false
 bridge.hideCode()
}
scan.onclose=()=>clearCode('')
async function showCode(){
 if(!origin)return
 if(!scan.open)scan.showModal()
 clearCode('正在生成…')
 const turn=generation
 q('#scan button.softbtn').disabled=true
 const result=await bridge.showCode()
 if(turn!==generation||!scan.open)return
 if(!result||result.error)return clearCode(result?.error||'请重试')
 const {pixels,expires}=result
 const width=canvas.width=canvas.height=(pixels.length+8)*6
 const ctx=canvas.getContext('2d')
 ctx.fillStyle='#fff'
 ctx.fillRect(0,0,width,width)
 ctx.fillStyle='#101826'
 pixels.forEach((row,y)=>row.forEach((dark,x)=>{if(dark)ctx.fillRect((x+4)*6,(y+4)*6,6,6)}))
 canvas.hidden=false
 copyButton.disabled=false
 scanNote.hidden=true
 q('#scan button.softbtn').disabled=false
 let checking=false, next=0
 async function update(){
   const now=Date.now(), secs=Math.ceil((expires-now)/1000)
   if(secs<=0)return clearCode('邀请已过期，请重新生成')
   scanTime.textContent=Math.floor(secs/60)+':'+String(secs%60).padStart(2,'0')+' 后失效 · 仅可使用一次'
   if(checking||now<next)return
   next=now+2000
   checking=true
   try{
     const state=await bridge.codeStatus()
     if(turn!==generation)return
     if(state==='used')clearCode('新设备已领取配对信息')
     else if(state!=='waiting')clearCode('邀请已失效，请重新生成')
   }catch{if(turn===generation)clearCode('连接中断，请重新生成')}
   finally{checking=false}
 }
 countdown=setInterval(update,500)
 update()
}
function openSettings(){
 close()
 for(const k of ['goals','link'])q('#'+k).checked=prefs[k]
 q('#period').value=prefs.period
 q('#theme').value=prefs.theme
 config.showModal();status();showConflicts()
}
function theme(){document.documentElement.style.colorScheme=prefs.theme==='auto'?'light dark':prefs.theme}
q('#theme').onchange=e=>{prefs.theme=e.target.value;theme();persist()}
q('#goals').onchange=e=>{prefs.goals=e.target.checked;sidebar();persist()}
q('#period').onchange=e=>{
 if(e.target.value&&e.target.checkValidity()) prefs.period=Number(e.target.value)
 else e.target.value=prefs.period
 persist();tick()
}
q('#link').onchange=e=>{
 prefs.link=e.target.checked
 if(origin&&prefs.timer) link(prefs.timer,!prefs.link)
 else linkStatus=''
 persist();tick();status()
}
async function pair(source){
 const connect=source!=='unpair'
 if(pairing||syncing||exchanging)return q('#feedback').textContent='正在同步，稍后再试'
 if(!connect&&prefs.timer&&prefs.link)return q('#feedback').textContent='先结束专注，或关闭联动后再断开'
 pairing=true
 try {
   if(connect){
     const next=await bridge.pair(source)
     if(!next)return
     if(next.error){cloud=next.error;return}
     origin=next.url
   }else{
     await bridge.unpair();origin=null
   }
   tag=null;cloud='';linkStatus=''
   for(const [k,v] of Object.entries(prefs.days)){
     if(!v.slots.length)delete prefs.days[k]
     else prefs.days[k]={slots:v.slots,dirty:true}
   }
   prefs.outbox=[]
   prefs.server=origin
   if(origin&&prefs.link&&prefs.timer)link(prefs.timer)
   persist();showConflicts();syncSoon()
 }catch{cloud='导入失败，请核对配对文件、钥匙串和服务地址'}
 finally{pairing=false;status()}
}
function syncSoon(){
 clearTimeout(nextSync)
 if(origin)nextSync=setTimeout(syncNow,500)
}
async function syncNow(){
 if(!origin||pairing||syncing)return
 if(drag||draft||moving!==null){syncSoon();return}
 syncing=true
 cloud='同步中…';status()
 let changed=false
 try{
   const result=await bridge.exchange('plans',null,tag)
   if(result.status===200){
     if(drag||draft||moving!==null){syncSoon();return}
     for(const [key,server] of Object.entries(result.data.days))
       changed=Book.merge(prefs,key,server)||changed
     tag=result.tag
   }
   for(const [key,local] of Object.entries(prefs.days)){
     if(!local.dirty||local.conflict)continue
     const sent=local.slots
     const r=await bridge.exchange('plans',{date:key,base:local.rev||'',slots:sent})
     if(r.status===409) Book.merge(prefs,key,r.data)
     else Book.saved(prefs,key,sent,r.data)
     changed=true
   }
   if(Object.values(prefs.days).some(v=>v.dirty&&!v.conflict)){cloud='待同步';syncSoon()}
   else cloud='计划已同步'
 }catch{cloud='同步失败 · 稍后重试'}
 finally{
   syncing=false
   if(changed){persist();if(!drag&&moving===null)draw();if(config.open)showConflicts()}
   status()
 }
}
function link(timer,stop=false){
 const commands=prefs.outbox??=[]
 const cmd=Book.command(timer,stop)
 if(commands.at(-1)?.session===cmd.session)commands.pop()
 commands.push(cmd)
 linkStatus='等待手机响应'
 persist()
 focusSync()
}
let lastSent=0
async function focusSync(){
 if(!origin||exchanging||pairing)return
 const commands=prefs.outbox??=[]
 if(!commands.length&&!(prefs.link&&prefs.timer))return
 exchanging=true
 try {
   let current=(await bridge.exchange('focus')).data
   while(true){
     const pending=commands[0]
     if(!pending&&!(prefs.link&&prefs.timer))break
     const cmd=pending||Book.command(prefs.timer)
     if(current.state!=='stopped'&&current.session!==cmd.session){
       if(cmd.state!=='stopped'){linkStatus='另一台电脑正在联动';break}
     } else if(cmd.state!=='stopped'||current.state!=='stopped'){
       if(!pending&&current.session===cmd.session&&current.state===cmd.state&&Date.now()-lastSent<45000){
         linkStatus=ackText(current)
         break
       }
       const result=await bridge.exchange('focus',{base:current.rev,...cmd})
       if(result.status===409){linkStatus='联动状态已变更';break}
       current=result.data
       lastSent=Date.now()
     }
     linkStatus=cmd.state==='stopped'?'':ackText(current)
     if(!pending)break
     if(commands[0]===pending)commands.shift()
     persist()
     if(!commands.length)break
   }
 }catch(e){linkStatus=e.message.includes('更新同步服务')?'请更新同步服务':'手机联动暂时离线'}
 finally{exchanging=false;tick();status()}
}
function ackText(remote){
 return remote.ack==='applied'?'手机已响应':remote.ack==='busy'?'手机有独立专注':'等待手机响应'
}
async function boot(){
 const loaded=await bridge.load()
 prefs=loaded.data||Book.fresh()
 origin=loaded.origin
 if(!loaded.data&&!persist())throw Error('无法建立日程文件')
 if(loaded.pairError)cloud='配对失效，请重新导入'
 if(origin&&prefs.server&&prefs.server!==origin) throw Error('配对信息不一致')
 theme();draw(true)
 bridge.onAction(action)
 bridge.linkReady()
 lastMinute=Math.floor(Date.now()/60000)
 setInterval(()=>{
   const minuteNow=Math.floor(Date.now()/60000)
   if(lastMinute!==minuteNow&&!drag&&moving===null){
     if(day===Book.index(lastMinute*60000)&&day!==today()) day=month=today()
     lastMinute=minuteNow;draw()
   }else tick()
 },1000)
 setInterval(syncNow,60000)
 setInterval(focusSync,5000)
 window.addEventListener('focus',syncNow)
 syncNow();focusSync()
}
boot().catch(()=>{
 q('#message').hidden=false
 q('#message').textContent='日程未能载入，请检查本地文件后重启息间'
 root.querySelectorAll('button').forEach(b=>b.disabled=true)
})
