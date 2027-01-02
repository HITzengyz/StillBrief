// Calendar days use the same UTC+8 boundary as the Android time book.
const Book=(()=>{
  const dayMs=86400000, offset=28800000
  const index=ms=>Math.floor((ms+offset)/dayMs)
  const date=d=>new Date(d*dayMs).toISOString().slice(0,10)
  const minute=ms=>Math.floor((ms+offset-index(ms)*dayMs)/60000)
  const id=()=>crypto.randomUUID()
  const projects=[
    ['thesis','专注工作','blue'], ['go','学习','purple'], ['gym','健身','green'],
    ['paint','画画','purple'], ['rest','自由时间','amber']
  ]
  function activeTime(timer,now) {
    return timer.spent+(timer.since===null?0:Math.max(0,now-timer.since))
  }
  function remaining(t,now,interval) {
    const c=t?.clock
    if(!c) return t?interval-activeTime(t,now)%interval:interval
    const delta=t.since==null?0:Math.max(0,now-t.since)
    const left=delta<c.left?c.left-delta:interval-(delta-c.left)%interval
    const end=t.since!=null&&c.rounds?t.since+c.left+(c.rounds-1)*interval:Infinity
    return Math.max(0,Math.min(left,end-now,(c.deadline||Infinity)-now))
  }
  function parts(timer,now) {
    if (!timer || timer.since===null || timer.since>=now) return []
    const result=[]
    const {title,name,project,session}=timer
    for (let d=index(timer.since);d<=index(now);d++) {
      const from=d===index(timer.since)?(timer.since+offset-d*dayMs)/60000:0
      const until=d===index(now)?(now+offset-d*dayMs)/60000:1440
      if (until>from) result.push({d,slot:{from,until,project,name,title,session,id:session+'-'+timer.since+'-'+d}})
    }
    return result
  }
  // All moves are previewed together. A fixed block can push later work
  // further down, but no proposal may cross midnight or rearrange actuals.
  function shift(slots,logs,at) {
    const last=logs.reduce((a,b)=>!a||b.until>a.until?b:a,null)
    if(!last||last.until>at)return null
    // A pause splits a session into records. Match its original start, even
    // if the final stretch began in the next plan's time slot.
    const starts=logs.filter(l=>!last.session||l.session!==last.session)
    const first=last.session?Math.min(...logs.filter(l=>l.session===last.session).map(l=>l.from)):last.from
    const plan=slots.find(s=>s.project===last.project&&s.from<=first&&first<s.until&&
        (!s.title||!last.title||s.title===last.title))
    if(!plan||last.until<=plan.until)return null
    const finish=Math.ceil(last.until), delay=finish-plan.until
    const anchors=[], movable=[]
    for(const s of slots){
      const started=starts.some(l=>l.project===s.project&&s.from<=l.from&&l.from<s.until)
      if(s.fixed||s.from<plan.until||started)anchors.push(s)
      else movable.push(s)
    }
    if(!movable.some(s=>s.from<finish))return null
    let cursor=finish
    const moved=[]
    for(const s of movable){
      const length=s.until-s.from
      let from=Math.max(cursor,s.from+delay)
      for(const a of anchors)if(from<a.until&&a.from<from+length)from=a.until
      cursor=from+length
      if(cursor>1440)return null
      moved.push([s,{...s,from,until:cursor}])
    }
    return {delay,moved,slots:anchors.concat(moved.map(v=>v[1])).sort((a,b)=>a.from-b.from)}
  }
  function review(days,logs,d){
    const sum=items=>items.reduce((n,s)=>n+s.until-s.from,0)
    const key=date(d), actual=logs[key]||[]
    const longest=actual.reduce((a,b)=>!a||b.until-b.from>a.until-a.from?b:a,null)
    const over=new Map()
    // Compare named work per day, so pausing/resuming never counts as two overruns.
    for(let i=d-6;i<=d;i++){
      const planned=new Map()
      for(const s of days[date(i)]?.slots||[]){
        if(!s.title)continue
        const id=JSON.stringify([s.project,s.title])
        planned.set(id,(planned.get(id)||0)+s.until-s.from)
      }
      for(const [id,expected] of planned){
        const [project,title]=JSON.parse(id)
        const spent=sum((logs[date(i)]||[]).filter(s=>s.project===project&&s.title===title))
        if(spent>expected){
          const r=over.get(id)||{title,count:0,extra:0}
          r.count++;r.extra+=spent-expected;over.set(id,r)
        }
      }
    }
    const recurring=[...over.values()].filter(s=>s.count>=2).sort((a,b)=>b.extra-a.extra)[0]
    return {planned:sum(days[key]?.slots||[]),actual:sum(actual),longest,recurring}
  }
  return {projects,index,date,minute,id,activeTime,remaining,parts,shift,review}
})()
if(typeof module!=="undefined")module.exports=Book
