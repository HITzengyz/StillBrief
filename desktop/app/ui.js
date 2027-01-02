const root=document.getElementById('sbdesk26');
const q=s=>root.querySelector(s), frame=q('.frame'),chart=q('.chart'),form=q('form');
const glyphs={
  bell:'<path d="M5.5 10a6.5 6.5 0 0 1 13 0c0 5 2 5.5 2 7H3.5c0-1.5 2-2 2-7M10 20a2.5 2.5 0 0 0 4 0"/>',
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
const {invoke,Channel}=window.__TAURI__.core
const config=q('.config'),inbox=q('#briefs'),workday=q('#workday'),fields=form.elements
const dt=d=>new Date(d*dayMs), idx=d=>Math.round(d/dayMs), wd=d=>(dt(d).getUTCDay()+6)%7
const md=d=>(dt(d).getUTCMonth()+1)+'月'+dt(d).getUTCDate()+'日'
const today=()=>Book.index(Date.now()), nowMin=()=>Book.minute(Date.now())
const start=0,end=1440
let day=today(),month=day,week=false,zoom=false,drag=null,draft=null,ignoreClick=false
let prefs,origin,entries=[],projectMap,linkStatus='',cloud='',lastMinute=0
let messageTimer,briefs=[],briefVersion=''
function toast(text){
 clearTimeout(messageTimer)
 q('#message').textContent=text
 q('#message').hidden=false
 messageTimer=setTimeout(()=>q('#message').hidden=true,3500)
}
// Only send edited fields. The native service owns pairing, timers and sync.
let saved, writes=Promise.resolve(), revision=0, refreshPending=false
function accept(snapshot){
 prefs=snapshot.data
 briefs=snapshot.briefs??[]
 saved=structuredClone(prefs)
 origin=snapshot.origin
 cloud=snapshot.cloud
 linkStatus=snapshot.link
}
async function refresh(){
 const request=++revision
 await writes
 const loaded=await invoke('load')
 if(request!==revision)return
 if(draft||drag||moving!==null){
   refreshPending=true
   return
 }
 refreshPending=false
 const redraw=JSON.stringify([prefs.days,prefs.logs,prefs.timer,prefs.queue])!==
   JSON.stringify([loaded.data.days,loaded.data.logs,loaded.data.timer,loaded.data.queue])
 accept(loaded)
 if(redraw)draw()
 else tick()
 status()
 if(config.open)showConflicts()
}
function change(command,args){
 ++revision
 writes=writes.then(()=>invoke(command,args)).catch(e=>toast(String(e)))
 writes.then(refresh)
 return writes
}
function persist(){
 const patch={}
 for(const key of ['theme','goals','period','link','queue','desktop_widget','receive_briefs','brief_banner','brief_read','notes']){
   if(JSON.stringify(saved[key])!==JSON.stringify(prefs[key]))patch[key]=prefs[key]
 }
 for(const key of ['days','logs']){
   for(const [date,value] of Object.entries(prefs[key])){
     const before=key==='days'?saved.days[date]?.slots:saved.logs[date]
     const slots=key==='days'?value.slots:value
     if(JSON.stringify(before)!==JSON.stringify(slots))(patch[key]??={})[date]={before,slots}
   }
 }
 saved=structuredClone(prefs)
 return change('edit',{patch:structuredClone(patch)})
}
function catchUp(){if(refreshPending)queueMicrotask(refresh)}
function list(d,type){
 const key=Book.date(d)
 return type?prefs.logs[key]||[]:prefs.days[key]?.slots||[]
}
function row(d,type,slot,live=false){
 const {id,project,name,title,from:a,until:b}=slot
 const c=projectMap.get(project)?.[2]||'amber'
 return {d,type,a,b,id,project,name,title:title||name,c,live,locked:!!slot.session&&slot.session===prefs.timer?.session,fixed:slot.fixed===true}
}
function reload(){
 projectMap=new Map(Book.projects.map(p=>[p[0],p]))
 for(const {slots} of Object.values(prefs.days))
   for(const s of slots) if(!projectMap.has(s.project)) projectMap.set(s.project,[s.project,s.name,'amber'])
 for(const list of [...Object.values(prefs.logs),prefs.queue])
   for(const s of list) if(!projectMap.has(s.project)) projectMap.set(s.project,[s.project,s.name||s.title||'其他','amber'])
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
   if(!week&&type){
     const review=button('day-review','回顾','查看当天回顾')
     review.dataset.do='review';head.append(review)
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
     const name=elem('b','',(e.fixed?'⌖ ':'')+e.title);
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
function tick() {
 const t=prefs.timer, now=Date.now(), running=t?.since!=null
 const ms=t?Book.activeTime(t,now):0, interval=(t?.minutes||prefs.period)*60000
 const remaining=Math.ceil(Book.remaining(t,now,interval)/1000)
 const time=clock(remaining)
 q('.time').textContent=time
 q('.countlabel small').textContent=t?(t.clock?.mode==='SINGLE'?'单次专注':'循环 · 第 '+(Math.floor(ms/interval)+1)+' 轮'):'自动循环'
 q('.countlabel b').textContent=t?(running?'下次检查':'已暂停'):'检查间隔'
 const current=list(today(),0).find(s=>s.from<=nowMin()&&nowMin()<s.until)
 const title=t?.title||current?.title||current?.name||'自由专注'
 q('.focusname').textContent=title
 const subject=noteSubject()
 const note=prefs.notes?.[subject.key]
 q('.nowtask').title='记下下一步 · '+subject.title
 const resume=q('#next-step')
 resume.textContent=note?'下次继续 · '+note:''
 resume.hidden=!note||zoom
 const detail=t?'已记录 '+Math.floor(ms/60000)+' 分钟':current?'当前计划':'开始后记录实际用时'
 q('.elapsed').textContent=detail+(origin&&prefs.link&&linkStatus?' · '+linkStatus:'')
 const state=t?(running?'running':'paused'):'idle'
 if(q('[data-do=pause]').dataset.state!==state){
   q('[data-do=pause]').dataset.state=state
   const play=q('[data-do=pause]')
   play.innerHTML=svg(running?'pause':'play')
   play.title=running?'暂停':t?'继续':'开始'
   play.setAttribute('aria-label',play.title)
   q('[data-do=stop]').hidden=!t
 }
}
// Keep a single navigation state across WebView shortcuts and the native toolbar.
let lastChrome
function syncChrome(){
 if(!prefs)return
 const mac=root.dataset.platform==='macos'
 const settings={label:mac?q('.dayname').textContent:'',week:mac&&week,mini:mac&&zoom,
   locked:mac&&(config.open||scan.open||inbox.open||workday.open||!form.hidden),theme:prefs.theme}
 const token=JSON.stringify(settings)
 if(lastChrome===token)return
 lastChrome=token
 invoke('chrome',settings).catch(()=>{
   lastChrome=undefined
   root.classList.remove('toolbar')
 })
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
 sidebar();fillGrid();tick();status();syncChrome()
 const shift=shiftForToday()
 const advice=q('.shift-advice')
 advice.hidden=!shift||zoom
 if(shift)advice.textContent='比计划晚了 '+shift.delay+' 分钟 · 查看顺延建议  ›'
 if(!zoom){
   const target=day===today()?Math.max(0,nowMin()-155):(entries[0]?.a??540)-60
   chart.scrollTop=scroll?Math.max(0,target*prefs.spacing/60):old
 }
}
function close(){workday.close();inbox.close();scan.close();draft=null;form.hidden=true;if(config.open) config.close();catchUp()}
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
 if(o.locked)return toast('本次专注结束后可以调整这段记录')
 const pending=o.type===2
 draft={...o}
 form.hidden=false
 q('.edtitle').textContent=pending?'待安排事项':o.idea?'转为日程':md(o.d)+(o.type?' · 实际记录':' · 计划')
 fields.subject.value=o.title||''
 fields.group.replaceChildren()
 for(const [id,name] of projectMap.values()) fields.group.add(new Option(name,id))
 fields.group.value=o.project||'thesis'
 q('#length').hidden=!pending
 q('#fixed-line').hidden=o.type!==0
 fields.fixed.checked=!!o.fixed
 const chooseDay=!!o.idea&&!pending
 q('#plan-date').hidden=!chooseDay
 fields.ondate.disabled=!chooseDay
 fields.ondate.required=chooseDay
 fields.ondate.value=chooseDay&&o.d!=null?Book.date(o.d):''
 q('#plan-hint').hidden=!chooseDay||!o.provisional
 q('#times').hidden=pending
 fields.begin.disabled=fields.finish.disabled=pending
 fields.duration.disabled=!pending
 fields.begin.required=fields.finish.required=!pending
 fields.duration.required=pending
 fields.duration.value=o.duration||45
 fields.begin.value=chooseDay&&o.a==null?'':clock(o.a||0)
 fields.finish.value=chooseDay&&o.b==null?'':clock(Math.ceil(o.b||0)%1440)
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
 else prefs.days[key]={...prefs.days[key],slots:items,dirty:true}
}
function commit(o,remove=false){
 const id=o.id||o.idea||Book.id()
 if(o.idea&&!o.id&&scheduledIdea(o.idea))return fail('这件事已经安排过了')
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
     items.push({id,project:o.project,name:o.name,title:o.title,from:o.a,until:o.b,...(o.fixed?{fixed:true}:{})})
   }
   if(original!==o.d)updateList(original,o.type,list(original,o.type).filter(s=>s.id!==id))
   updateList(o.d,o.type,items)
   if(o.todo)prefs.queue=prefs.queue.filter(t=>t.id!==o.todo)
 }
 if(o.brief)prefs.brief_read=[...new Set([...(prefs.brief_read||[]),o.brief])].slice(-80)
 if(o.idea&&o.type===0){day=month=o.d;week=false}
 close();persist();draw()
 if(o.idea&&o.type===0)chart.scrollTop=Math.max(0,(o.a-75)*prefs.spacing/60)
 return true
}
function saveDraft(){
 if(!form.reportValidity())return
 const project=fields.group.value,title=fields.subject.value.trim()
 if(!title)return fail('请输入事项')
 const o={...draft,project,name:projectMap.get(project)[1],title,duration:+fields.duration.value}
 if(o.type===0)o.fixed=fields.fixed.checked
 if(o.idea&&o.type===0)o.d=fields.ondate.valueAsNumber/dayMs
 o.a=minute(fields.begin.value);o.b=minute(fields.finish.value)||1440
 if(o.type===1&&o.id){
   if(o.a===Math.floor(draft.a))o.a=draft.a
   if(o.b===Math.ceil(draft.b))o.b=draft.b
 }
 return commit(o)
}
fields.begin.addEventListener('change',()=>{
 if(draft?.idea&&draft.provisional&&fields.begin.value){
   fields.finish.value=clock(Math.min(1440,minute(fields.begin.value)+30)%1440)
 }
})
fields.finish.addEventListener('change',()=>{if(draft)draft.provisional=false;q('#plan-hint').hidden=true})
function task(i,d,pos){
 const t=prefs.queue[i], a=Math.min(pos,1440-t.duration)
 return {d,a,b:a+t.duration,project:t.project,name:projectMap.get(t.project)[1],title:t.title,type:0,todo:t.id,idea:t.id?.startsWith('msg-')?t.id:null}
}
function timerChange(key,o){
 close()
 return change('timer',{action:key,item:o?{id:o.id||"",title:o.title,project:o.project,name:o.name}:null})
}
form.addEventListener('submit',e=>{e.preventDefault();saveDraft()})
async function release(){
 if(scan.open)scan.close()
 await writes
 // Restore the current viewport and any unfinished form when recreating the webview.
 const formDraft=draft?{draft,before:draft.type===0&&draft.d!=null?list(draft.d,0):null,fixed:fields.fixed.checked,values:Object.fromEntries(new FormData(form))}:null
 await invoke('release_window',{view:{day,week,month,zoom,scroll:chart.scrollTop,
   noSide:frame.classList.contains('noside'),formDraft,settings:config.open,inbox:inbox.open,
   note:workday.open&&q('.work-body textarea')?{key:q('.work-body textarea').dataset.key,text:q('.work-body textarea').value}:null,at:today()}})
}
function action(key){
 if(key==='release')return release()
 if(key==='changed')return refresh()
 if((workday.open||inbox.open)&&['today','add','settings'].includes(key))return
 if(zoom&&['settings','add','today','open-link','briefs','note','review','shift'].includes(key))return compact().then(()=>action(key))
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
     const unchanged=fields.fixed.checked===!!draft.fixed && o.title===draft.title && o.project===draft.project && fields.begin.value===clock(o.a) && fields.finish.value===clock(o.b%1440)
     if(unchanged||saveDraft())timerChange('start',o);break}
   case 'stop':case 'pause':timerChange(key);break
   case 'compact':compact();break
   case 'settings':openSettings();break
   case 'review':showDayReview();break
   case 'note':editNote();break
   case 'shift':previewShift();break
   case 'hide-workday':workday.close();break
   case 'briefs':
     if(scan.open||config.open||workday.open||draft||drag)return toast('有新摘要，处理完当前内容后可点铃铛查看')
     if(!inbox.open)inbox.showModal()
     renderBriefs()
     break
   case 'hide-briefs':inbox.close();break
   case 'read-all':readBriefs(briefs.map(b=>b.id));break
   case 'open-link':
     if(workday.open||inbox.open)return toast('请先完成当前操作，再打开配对链接')
     if(origin)return toast('已连接服务器，请先断开配对')
     if(!form.hidden)return toast('请先完成编辑，再打开配对链接')
     if(!config.open)openSettings()
     pair(key);break
   case 'pair':case 'paste-link':case 'unpair':pair(key);break
   case 'copy-link':copyLink();break
   case 'show-code':showCode();break
   case 'hide-code':if(scan.open)scan.close();break
   case 'sync':case 'wake':invoke('sync_now');refresh();break
 }
}
async function compact(){
 close()
 const next=await invoke('compact',{on:!zoom})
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
 if(ev.ctrlKey&&!ev.metaKey){
   if(ev.key==='q'){ev.preventDefault();writes.then(()=>invoke('quit_main'));return}
   if(config.open||!form.hidden||scan.open||inbox.open||workday.open)return
   const cmd={n:'add',t:'today',',':'settings',w:'release','1':'day','2':'week'}[ev.key]
   if(cmd){ev.preventDefault();if(cmd==='release')invoke('close_main');else action(cmd);return}
 }
 if(scan.open||inbox.open||workday.open)return
 if(root.dataset.platform==='windows'&&ev.key==='F6'&&!config.open&&form.hidden&&!zoom){
   ev.preventDefault()
   const stops=['aside .dates [aria-pressed=true]','.top [data-do=today]','.chart','.foot [data-do=pause]']
     .map(q).filter(n=>n&&n.getClientRects().length)
   const current=stops.findIndex(n=>n.closest('aside,.top,.chart,.foot').contains(document.activeElement))
   const index=current<0?(ev.shiftKey?stops.length-1:0):(current+(ev.shiftKey?-1:1)+stops.length)%stops.length
   stops[index]?.focus()
   return
 }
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
 if(orig?.live||orig?.locked)return;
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
 const {lane,a,orig,next}=drag;drag=null;q('.ghost')?.remove();catchUp();
 if(next){ignoreClick=true;setTimeout(()=>ignoreClick=false,50);if(orig)commit(next);else edit(next)}
 else if(!orig)edit({d:+lane.dataset.day,a,b:Math.min(a+60,end),type:+lane.dataset.type,c:'blue'});
});
window.addEventListener('pointercancel',()=>{drag=null;q('.ghost')?.remove();catchUp()});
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
root.addEventListener('dragend',()=>{moving=null;q('.ghost')?.remove();catchUp()});
let pairing=false
function conflicts(){
 return Object.entries(prefs.days).filter(([,v])=>v.conflict)
}
function daySheet(title,confirm,apply){
 if(draft||drag){toast('请先保存或取消正在编辑的内容');return}
 const body=q('.work-body'),actions=q('.work-actions')
 body.replaceChildren();actions.replaceChildren()
 q('#work-title').textContent=title
 if(apply){
   const cancel=button('softbtn','取消'),save=button('solid',confirm)
   cancel.onclick=()=>workday.close()
   save.onclick=apply
   actions.append(cancel,save)
 }
 workday.showModal()
 return body
}
function noteSubject(){
 const latest=list(today(),1).reduce((a,b)=>!a||b.until>a.until?b:a,null)
 const current=list(today(),0).find(s=>s.from<=nowMin()&&nowMin()<s.until)
 const item=prefs.timer||current||latest
 const title=item?.title||item?.name||'自由专注'
 return {title,key:JSON.stringify([item?.project||'thesis',title])}
}
function editNote(restore=null){
 const {title,key}=restore?{title:JSON.parse(restore.key)[1],key:restore.key}:noteSubject()
 const input=elem('textarea')
 input.maxLength=280;input.rows=4;input.placeholder='下次从哪里继续？'
 input.setAttribute('aria-label','下一步')
 input.dataset.key=key
 input.value=restore?.text??prefs.notes?.[key]??''
 const body=daySheet('下次继续','保存',()=>{
   const value=input.value.trim()
   prefs.notes??={}
   if(value)prefs.notes[key]=value
   else delete prefs.notes[key]
   workday.close();persist();tick()
 })
 if(!body)return
 body.append(elem('p',null,title),input)
 input.focus()
}
function shiftForToday(){
 if(day!==today()||week||prefs.timer)return null
 return Book.shift(list(day,0),list(day,1),nowMin()+1)
}
function previewShift(){
 const plan=shiftForToday()
 if(!plan)return
 const original=JSON.stringify([day,list(day,0),list(day,1)])
 const body=daySheet('顺延 '+plan.delay+' 分钟','确认调整',()=>{
   if(original!==JSON.stringify([day,list(day,0),list(day,1)])||prefs.timer){
     workday.close();toast('日程已更新，请重新查看');return
   }
   updateList(day,0,plan.slots)
   workday.close();persist();draw()
 })
 if(!body)return
 body.append(elem('p',null,'固定时间的安排保留在原位。'))
 for(const [a,b] of plan.moved){
   const row=elem('div','metric')
   row.append(elem('span',null,a.title||a.name),elem('b',null,clock(a.from)+'–'+clock(a.until)+' → '+clock(b.from)+'–'+clock(b.until)))
   body.append(row)
 }
}
function showDayReview(){
 const {planned,actual,longest,recurring}=Book.review(prefs.days,prefs.logs,day)
 const body=daySheet(md(day)+' · 回顾')
 if(!body)return
 function metric(name,value){
   const line=elem('div','metric')
   line.append(elem('span',null,name),elem('b',null,value))
   body.append(line)
 }
 body.append(elem('p',null,'按已记录的时段统计，正在计时的部分暂未计入。'))
 metric('计划',dur(planned));metric('实际记录',dur(actual))
 if(longest)metric('最长连续记录',clock(longest.from)+'–'+clock(Math.ceil(longest.until))+' · '+dur(longest.until-longest.from))
 if(recurring)metric('近 7 天 · '+recurring.title,recurring.count+' 天超时，共 '+dur(recurring.extra))
}
function scheduledIdea(id){
 for(const [date,data] of Object.entries(prefs.days)){
   const slot=data.slots.find(s=>s.id===id)
   if(slot)return {date,slot}
 }
}
function reviewIdea(b,s,pending){
 const existing=scheduledIdea(s.id)
 const queued=prefs.queue.find(t=>t.id===s.id)
 inbox.close()
 if(existing){
   week=false;select(Date.parse(existing.date)/dayMs)
   chart.scrollTop=Math.max(0,(existing.slot.from-75)*prefs.spacing/60)
   return
 }
 if(pending&&queued)return edit({...queued,type:2})
 const title=queued?.title||s.title
 const project=queued?.project||'thesis'
 if(pending)return edit({type:2,idea:s.id,title,project,duration:30,brief:b.id})
 const d=s.date?Date.parse(s.date)/dayMs:undefined
 const a=s.start?minute(s.start):undefined
 const until=s.end?minute(s.end):a==null?undefined:Math.min(1440,a+30)
 edit({idea:s.id,d:Number.isInteger(d)?d:undefined,a,b:until,title,project,
   provisional:!s.end,fixed:!!s.start,type:0,todo:queued?.id,brief:b.id})
}
function briefActions(card,b){
 const ideas=b.suggestions?.length?b.suggestions:[{id:'msg-'+b.id.slice(0,60),title:Array.from(b.text.split('\n')[0]).slice(0,64).join('')}]
 for(const s of ideas){
   const slot=scheduledIdea(s.id)
   const queued=prefs.queue.some(t=>t.id===s.id)
   const row=elem('div','idea-row')
   if(s.date||s.start||ideas.length>1){
     row.append(elem('span',null,[s.date?.slice(5),s.start,s.title].filter(Boolean).join(' · ')))
   }
   const actions=elem('div','line')
   const convert=button('softbtn convert',slot?'查看日程':'转为日程')
   convert.onclick=()=>reviewIdea(b,s,false)
   actions.append(convert)
   if(!slot){
     const later=button('later',queued?'查看待办':'存入待安排')
     later.onclick=()=>reviewIdea(b,s,true)
     actions.append(later)
   }
   row.append(actions)
   card.append(row)
 }
}
function readBriefs(ids){
 prefs.brief_read=[...new Set([...(prefs.brief_read||[]),...ids])].slice(-80)
 persist()
 renderBriefs()
}
function renderBriefs(){
 const read=new Set(prefs.brief_read||[])
 const visible=origin&&prefs.receive_briefs!==false?briefs.filter(b=>b.at>Date.now()-dayMs):[]
 const n=visible.filter(b=>!read.has(b.id)).length
 const bell=q('.inbox')
 bell.classList.toggle('unread',n>0)
 bell.title=n?'手机摘要 · '+n+' 条未读':'手机摘要'
 bell.setAttribute('aria-label',bell.title)
 if(!inbox.open){
   if(briefVersion){q('.brief-list').replaceChildren();briefVersion=''}
   return
 }
 const help=!origin?'先在设置里配对手机和电脑。':prefs.receive_briefs===false?'已暂停接收。在设置里重新打开「接收手机摘要」。':
   linkStatus==='请更新同步服务'?'请先升级同步服务，才能接收手机摘要。':
   linkStatus==='手机联动暂时离线'?'连接暂时中断，恢复后自动接收新摘要。':
   visible.length?'最近 24 小时'+(n?' · '+n+' 条未读':''):
   '还没有摘要。在手机的「日历与多端同步」打开「发送摘要到电脑」，有值得看的消息时就会出现在这里。'
 q('#brief-status').textContent=help
 q('.read-all').hidden=n===0
 const version=JSON.stringify([visible,prefs.brief_read,prefs.queue,prefs.days])
 if(version===briefVersion)return
 briefVersion=version
 const list=q('.brief-list')
 list.replaceChildren()
 for(const b of visible){
   const card=elem('article',read.has(b.id)?'':'unread')
   const head=elem('div','line between')
   const d=Book.index(b.at)
   head.append(elem('time',null,(d===today()?'今天':'昨天')+' '+clock(Book.minute(b.at))))
   if(!read.has(b.id)){
     const seen=button('seen','标为已读')
     seen.onclick=()=>readBriefs([b.id])
     head.append(seen)
   }
   card.append(head,elem('div','body',b.text))
   briefActions(card,b)
   list.append(card)
 }
}
inbox.addEventListener('close',renderBriefs)
function status(){
 renderBriefs()
 const n=conflicts().length
 q('#sync').textContent=n?n+' 天计划冲突':cloud||(origin?'正在同步':'仅存本机')
 q('#sync').classList.toggle('problem',!!n||cloud.includes('失败'))
 if(config.open){
   q('#feedback').textContent=[cloud,linkStatus].filter(Boolean).join(' · ')
   q('[data-do=paste-link]').hidden=q('[data-do=pair]').hidden=!!origin
   q('[data-do=show-code]').hidden=q('[data-do=unpair]').hidden=q('[data-do=sync]').hidden=!origin
   q('#help').textContent=origin?origin+' · 手机和电脑都能控制同一轮专注。摘要需在手机端单独开启。':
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
       change('resolve',{key,rev:remote.rev,remote:server})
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
 const ok=await invoke('copy_link').catch(()=>false)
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
 invoke('hide_code')
}
scan.onclose=()=>clearCode('')
async function showCode(){
 if(!origin)return
 if(!scan.open)scan.showModal()
 clearCode('正在生成…')
 const turn=generation
 q('#scan button.softbtn').disabled=true
 const result=await invoke('show_code').catch(error=>({error}))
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
     const state=await invoke('code_status')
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
 for(const k of ['goals','link','receive_briefs','brief_banner'])q('#'+k).checked=prefs[k]!==false
 q('#banner-setting').hidden=prefs.receive_briefs===false
 q('#period').value=prefs.period
 q('#theme').value=prefs.theme
 q('#desktop_widget').value=prefs.desktop_widget||'off'
 config.showModal();status();showConflicts()
}
function theme(){
 document.documentElement.style.colorScheme=prefs.theme==='auto'?'light dark':prefs.theme
 syncChrome()
}
q('#desktop_widget').onchange=e=>{prefs.desktop_widget=e.target.value;persist()}
q('#theme').onchange=e=>{prefs.theme=e.target.value;theme();persist()}
q('#goals').onchange=e=>{prefs.goals=e.target.checked;sidebar();persist()}
q('#period').onchange=e=>{
 if(e.target.value&&e.target.checkValidity()) prefs.period=Number(e.target.value)
 else e.target.value=prefs.period
 persist();tick()
}
q('#receive_briefs').onchange=e=>{
 prefs.receive_briefs=e.target.checked
 q('#banner-setting').hidden=!prefs.receive_briefs
 if(!prefs.receive_briefs)briefs=[]
 persist();renderBriefs()
}
q('#brief_banner').onchange=e=>{prefs.brief_banner=e.target.checked;persist()}
q('#link').onchange=e=>{
 prefs.link=e.target.checked
 if(!prefs.link)linkStatus=''
 persist();tick();status()
}
async function pair(source){
 if(pairing)return
 pairing=true
 try{
   await writes
   if(source==='unpair')await invoke('unpair')
   else await invoke('pair',{source})
   await refresh()
 }catch(e){cloud=String(e);status()}
 finally{pairing=false}
}
async function boot(){
 const channel=new Channel()
 const pending=[]
 channel.onmessage=key=>pending.push(key)
 const loaded=await invoke('connect',{channel})
 accept(loaded)
 root.dataset.platform=loaded.platform
 if(loaded.platform==='macos'){
   root.classList.add('toolbar')
   q('#desktop-card').hidden=false
   const observe=new MutationObserver(syncChrome)
   for(const el of [config,scan,inbox,workday,form])observe.observe(el,{attributes:true,attributeFilter:['open','hidden']})
 }
 const v=loaded.view
 if(v){
   if(v.day!==v.at||v.at===today()){day=v.day??day;month=v.month??month}
   week=!!v.week
   frame.classList.toggle('noside',!!v.noSide)
 }
 theme();draw(true)
 if(v?.scroll!==undefined&&day===v.day)chart.scrollTop=v.scroll
 if(v?.zoom)await compact()
 if(v?.settings)openSettings()
 if(v?.formDraft){
   const {draft:restored,before}=v.formDraft
   if(before&&restored.d!=null&&JSON.stringify(before)!==JSON.stringify(list(restored.d,0))){
     toast('计划已在其他设备更新，请核对后保存')
   }
   edit(restored)
   fields.fixed.checked=!!v.formDraft.fixed
   for(const [key,val] of Object.entries(v.formDraft.values))fields[key].value=val
 }
 channel.onmessage=action
 for(const key of pending)action(key)
 if(v?.note)editNote(v.note)
 if(v?.inbox)action("briefs")
 if(v?.action)action(v.action)
 if(loaded.pendingLink&&!pending.includes('open-link'))action('open-link')
 lastMinute=Math.floor(Date.now()/60000)
 function update(){
   if(document.hidden)return
   const minuteNow=Math.floor(Date.now()/60000)
   if(lastMinute!==minuteNow&&!drag&&moving===null){
     if(day===Book.index(lastMinute*60000)&&day!==today())day=month=today()
     lastMinute=minuteNow
     if(zoom){tick();renderBriefs()}
     else draw()
   }else if(prefs.timer?.since!=null)tick()
 }
 setInterval(update,1000)
 document.addEventListener('visibilitychange',update)
}
boot().catch(()=>{
 q('#message').hidden=false
 q('#message').textContent='日程未能载入，请检查本地文件后重启息间'
 root.querySelectorAll('button').forEach(b=>b.disabled=true)
})
