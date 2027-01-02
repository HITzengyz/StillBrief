'use strict';
const el = id => document.getElementById(id);
const empty = {rev:'', slots:[]};
const today = () => new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(new Date());
const time = n => [Math.floor(n/60), n%60].map(v=>String(v).padStart(2,'0')).join(':');
const minutes = s => Number(s.slice(0,2))*60 + Number(s.slice(3,5));
const duration = n => (n>=60 ? Math.floor(n/60)+' 小时 ' : '')+(n%60 ? n%60+' 分钟' : '');
let token = sessionStorage.getItem('access') || '';
let tag='', day=today(), days={}, editing=null, dirty=false, busy=false, conflict=null;
const plan = () => days[day] || empty;

function status(s, bad=false) {
  el('message').textContent=s;
  el('message').classList.toggle('bad',bad);
}

async function request(url, payload) {
  const options={headers:{Authorization:'Bearer '+token}, redirect:'error', signal:AbortSignal.timeout(15000)};
  if(url==='/api/plans' && !payload && tag) options.headers['If-None-Match']=tag;
  if(payload) {
    options.method='POST';
    options.headers['Content-Type']='application/json';
    options.body=JSON.stringify(payload);
  }
  const response=await fetch(url,options);
  if(response.status===304) return [304,null];
  if(response.status===401) throw Error('访问令牌无效，请检查配对文件或重新登录。');
  if(response.status===400) throw Error('请检查项目、时间和标题。');
  if(!response.ok && response.status!==409) throw Error('服务器暂时不可用。');
  const result=await response.json();
  if(url==='/api/plans') tag=payload?'':response.headers.get('ETag');
  return [response.status,result];
}
async function perform(fn) {
  if(busy) return;
  busy=true;
  for(const id of ['planner','menu','auth']) el(id).inert=true;
  try { await fn(); }
  catch(e) { status(e.constructor===Error ? e.message : '连接失败，请检查服务后重试。当前修改仍在本页。',true); }
  finally {
    for(const id of ['planner','menu','auth']) el(id).inert=false;
    busy=false;
  }
}
function edit(s) {
  editing=s?.id || null;
  const defaults=[['thesis','专注工作'],['go','学习'],['gym','健身'],['paint','画画'],['rest','自由时间']];
  const projects=new Map(defaults);
  for(const d of Object.values(days)) for(const slot of d.slots) projects.set(slot.project,slot.name);
  el('project').replaceChildren(...Array.from(projects,([id,name])=>new Option(name,id)));
  el('project').value=s?.project || 'thesis';
  el('name').value=s?.title || '';
  const start=s?.from ?? Math.min(plan().slots.at(-1)?.until ?? 540, 1380);
  el('start').value=time(start);
  el('end').value=time(s?.until ?? start+60);
  el('heading').textContent=s?'编辑时段':'新的时段';
  el('remove').hidden=!s;
  el('error').textContent='';
  for(const row of el('list').children) row.classList.toggle('active',row.dataset.id===editing);
  dirty=false;
}
function leave() {
  return (!dirty && !conflict) || confirm('放弃尚未保存的修改？');
}
function render(k) {
  day=k;
  el('day').value=day;
  const date=new Date(day+'T00:00:00Z');
  el('title').textContent=new Intl.DateTimeFormat('zh-CN',{month:'long',day:'numeric',weekday:'long',timeZone:'UTC'}).format(date);
  const slots=plan().slots;
  const n=slots.reduce((a,s)=>a+s.until-s.from,0);
  el('total').textContent=n ? slots.length+' 段安排 · '+duration(n) : (k===today()?'今天':'这天')+'还没有安排';
  el('list').replaceChildren();
  if(!slots.length) {
    const p=document.createElement('p');
    p.textContent='留一段时间给最想做的事。';
    el('list').append(p);
  }
  for(const s of slots) {
    const row=document.createElement('button'), t=document.createElement('time');
    const span=document.createElement('span'), small=document.createElement('small');
    row.className='slot'; row.dataset.id=s.id;
    t.textContent=time(s.from)+'–'+time(s.until);
    span.textContent=s.title || s.name;
    small.textContent=(s.title?s.name+' · ':'')+duration(s.until-s.from);
    span.append(small); row.append(t,span);
    row.onclick=()=>{if(leave()) {edit(s);el('name').focus();}};
    el('list').append(row);
  }
  conflict=null;
  showConflict(false);
  edit(null);
}
function showConflict(on) {
  el('conflict').hidden=!on;
  for(const id of ['editor','list','add']) el(id).inert=on;
}
function synced() { status('已同步 · '+new Date().toLocaleTimeString('zh-CN',{hour12:false})); }
function refresh() {
  if(conflict || dirty) { status('先保存目前的修改，再同步。'); return; }
  perform(async()=>{
    const [code,data]=await request('/api/plans');
    if(code===304) {synced();return;}
    const old=plan().rev;
    days=data.days;
    sessionStorage.setItem('access',token);
    if(el('planner').hidden || old!==plan().rev) render(day);
    el('login').hidden=true;
    el('planner').hidden=el('menu').hidden=false;
    el('token').value='';
    synced();
  });
}
function save(slots,base) {
  perform(async()=>{
    const [code,result]=await request('/api/plans',{date:day,base,slots});
    if(code===409) {
      conflict={slots,result};
      el('other').textContent=result.slots.map(s=>time(s.from)+'–'+time(s.until)+'  '+(s.title || s.name)).join('\n') || '无计划';
      showConflict(true);
      status('尚未覆盖，请选一个版本。',true);
      return;
    }
    days[day]=result;
    render(day);
    synced();
  });
}
el('editor').oninput=()=>{dirty=true; el('error').textContent='';};
el('editor').onsubmit=e=>{
  e.preventDefault();
  const s={id:editing || crypto.randomUUID(),from:minutes(el('start').value),until:minutes(el('end').value),
    title:el('name').value.trim(),project:el('project').value,name:el('project').selectedOptions[0].text};
  if(plan().slots.find(v=>v.id===editing)?.fixed) s.fixed=true;
  const slots=plan().slots.filter(v=>v.id!==s.id).concat(s).sort((a,b)=>a.from-b.from);
  if(s.until<=s.from || slots.some((v,i)=>i>0 && v.from<slots[i-1].until) || slots.length>96) {
    el('error').textContent='结束要晚于开始，时段不能重叠，每天最多 96 段。'; return;
  }
  save(slots,plan().rev);
};
el('remove').onclick=()=>{
  if(editing && confirm('删除这个时段？同步后手机上也会移除。')) save(plan().slots.filter(s=>s.id!==editing),plan().rev);
};
el('mine').onclick=()=>save(conflict.slots,conflict.result.rev);
el('accept').onclick=()=>{days[day]=conflict.result;render(day);refresh();};
el('add').onclick=()=>{if(leave()) {edit(null);el('name').focus();}};
function go(k) {
  if(!/^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(k) || !leave()) {el('day').value=day;return;}
  render(k);
  refresh();
}
el('day').onchange=()=>go(el('day').value);
el('today').onclick=()=>go(today());
for(const [id,d] of [['prev',-1],['next',1]]) el(id).onclick=()=>go(new Date(Date.parse(day)+d*86400000).toISOString().slice(0,10));
el('refresh').onclick=refresh;
el('auth').onsubmit=e=>{e.preventDefault();token=el('token').value.trim();refresh();};
el('file').onchange=async()=>{
  try {
    const data=JSON.parse(await el('file').files[0].text());
    if(data.url!==location.origin) throw Error();
    token=data.token;
    refresh();
  } catch { status('请使用这个网址对应的配对文件。',true); }
};
el('pair').onclick=()=>perform(async()=>{
  const [,data]=await request('/api/pair');
  if(!data.url) throw Error('请在服务端配置 HTTPS 地址。');
  const link=document.createElement('a');
  link.href=URL.createObjectURL(new Blob([JSON.stringify(data)],{type:'application/json'}));
  link.download='StillBrief-pair.json';link.click();
  setTimeout(()=>URL.revokeObjectURL(link.href),2000);
  status('文件包含个人访问令牌。传到手机导入后，请妥善保管。');
});
el('exit').onclick=()=>{if(leave()){dirty=false;conflict=null;sessionStorage.removeItem('access');location.reload();}};
window.addEventListener('beforeunload',e=>{if(dirty || conflict){e.preventDefault();e.returnValue='';}});
function poll() { if(!document.hidden && !el('planner').hidden && !dirty && !conflict && !el('editor').contains(document.activeElement)) refresh(); }
setInterval(poll,120000);
document.addEventListener('visibilitychange',poll);
if(token) refresh();
