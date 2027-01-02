const {test}=require('node:test')
const assert=require('node:assert/strict')
const Book=require('../app/book.js')
const start=Date.parse('2026-12-30T23:59:30+08:00')

test('live records split at Beijing midnight and exclude time on pause',()=>{
 const timer={session:'a',title:'阅读',project:'go',name:'学习',since:start,spent:3000}
 const parts=Book.parts(timer,start+45000)
 assert.equal(parts.length,2)
 assert.equal(Book.date(parts[0].d),'2026-12-30')
 assert.equal(parts[0].slot.until,1440)
 assert.equal(parts[1].slot.until,.25)
 assert.equal(Book.activeTime(timer,start+45000),48000)
 assert.equal(Book.activeTime({...timer,since:null},start+50000),3000)
 assert.deepEqual(Book.parts({...timer,since:null},start+50000),[])
})
test('the live log never goes negative after a clock adjustment',()=>{
 const timer={since:start,spent:1000}
 assert.equal(Book.activeTime(timer,start-1),1000)
 assert.deepEqual(Book.parts(timer,start-1),[])
})

test('a finite relay keeps the phone offset across pauses and stops at zero',()=>{
 const t={since:start,spent:5000,clock:{left:2000,rounds:2,deadline:0}}
 assert.equal(Book.remaining(t,start+1000,60000),1000)
 assert.equal(Book.remaining(t,start+2000,60000),60000)
 assert.equal(Book.remaining(t,start+62000,60000),0)
 assert.equal(Book.remaining(t,start+70000,60000),0)
 assert.equal(Book.remaining({...t,since:null},start+70000,60000),2000)
 t.clock.deadline=start+1500
 assert.equal(Book.remaining(t,start+1000,60000),500)
})
test('preview preserves a meeting, avoids overlaps and cannot be applied twice',()=>{
 const slots=[[600,660],[660,690],[705,735,true],[740,800]].map(([from,until,fixed],id)=>({id,from,until,fixed,project:'go'}))
 const logs=[{from:600,until:700,project:'go'}]
 const shift=Book.shift(slots,logs,700)
 assert.equal(shift.delay,40)
 assert.deepEqual(shift.slots.map(s=>[s.id,s.from,s.until]),[[0,600,660],[2,705,735],[1,735,765],[3,780,840]])
 assert.equal(slots[1].from,660)
 assert.equal(Book.shift(shift.slots,logs,700),null)
 assert.equal(Book.shift(slots.concat({id:4,from:1410,until:1430}),logs,700),null)
})
test('resuming late still anchors the original plan and protects other started work',()=>{
 const slots=[[600,660],[660,690],[705,735]].map(([from,until],id)=>({id,from,until,project:'go'}))
 const logs=[[600,648],[675,700]].map(([from,until])=>({from,until,project:'go',session:'one'}))
 const shift=Book.shift(slots,logs,700)
 assert.equal(shift.delay,40)
 assert.deepEqual(shift.moved.map(([s])=>s.id),[1,2])
 assert.equal(Book.shift(slots,[...logs,{project:'go',from:660,until:665}],700),null)
})
test('review only flags repeated overruns on distinct days',()=>{
 const d=Book.index(start), days={}, logs={}
 const s={from:540,until:570,title:'实验',project:'go'}
 for(const k of [d-1,d]){
   days[Book.date(k)]={slots:[s]}
   logs[Book.date(k)]=[{...s,until:560},{...s,from:570,until:590}]
 }
 const r=Book.review(days,logs,d)
 assert.equal(r.planned,30);assert.equal(r.actual,40)
 assert.equal(r.longest.until-r.longest.from,20)
 assert.deepEqual(r.recurring,{title:'实验',count:2,extra:20})
 delete logs[Book.date(d-1)]
 assert.equal(Book.review(days,logs,d).recurring,undefined)
})
