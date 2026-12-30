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
  const fresh=()=>({days:{},logs:{},queue:[],timer:null,link:true,period:35,theme:'auto',goals:true,spacing:74})
  const equal=(a,b)=>a.length===b.length && a.every((slot,i)=>
    ['id','project','name','title','from','until'].every(k=>slot[k]===b[i][k]))
  function merge(book,key,remote){
    const local=book.days[key]
    if (local?.rev===remote.rev && !local.conflict && !equal(local.slots,remote.slots)) return false
    if (local?.dirty && !equal(local.slots,remote.slots)) {
      if(local.conflict?.rev===remote.rev) return false
      local.conflict=remote
    } else {
      if (!local?.dirty && local?.rev===remote.rev && !local.conflict) return false
      book.days[key]={rev:remote.rev,slots:remote.slots}
    }
    return true
  }
  function saved(book,key,sent,remote) {
    const local=book.days[key]
    local.rev=remote.rev
    local.dirty=!equal(local.slots,sent)
  }
  function edit(book,key,slots) {
    book.days[key]={...book.days[key],slots,dirty:true}
  }
  function resolve(book,key,useServer){
    const day=book.days[key]
    book.days[key]=useServer?day.conflict:{rev:day.conflict.rev,dirty:true,slots:day.slots}
  }
  function activeTime(timer,now) {
    return timer.spent+(timer.since===null?0:Math.max(0,now-timer.since))
  }
  function start(book,slot,now) {
    if (book.timer) return
    const {title,project,name}=slot
    book.timer={title,project,name,session:id(),since:now,spent:0,minutes:book.period}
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
  function suspend(book,now,stop=false) {
    const t=book.timer
    if (!t) return
    for(const {d,slot} of parts(t,now)) {
      const list=book.logs[date(d)]??=[]
      const last=list.find(s=>s.session===slot.session && s.until===slot.from)
      if(last) last.until=slot.until
      else list.push(slot)
    }
    t.spent=activeTime(t,now)
    t.since=null
    if(stop) book.timer=null
  }
  function command(timer,stop=false) {
    return {session:timer.session,minutes:timer.minutes,
      state:stop?'stopped':timer.since===null?'paused':'running',
      edge:stop||timer.since===null?0:timer.since-timer.spent+timer.minutes*60000}
  }
  return {projects,index,date,minute,id,fresh,merge,saved,edit,resolve,activeTime,start,parts,suspend,command}
})()
if (typeof module!=='undefined') module.exports=Book
