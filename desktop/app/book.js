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
  return {projects,index,date,minute,id,activeTime,parts}
})()
if(typeof module!=="undefined")module.exports=Book
