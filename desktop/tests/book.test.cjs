const {test}=require('node:test')
const assert=require('node:assert/strict')
const B=require('../app/book.js')
const key='2026-12-30'
const start=Date.parse(key+'T23:59:30+08:00')
const task={project:'go',name:'学习',title:'阅读',id:'a',from:540,until:600}

test('rounds stay aligned through pause, cross-midnight logs exclude breaks',()=>{
 const state=B.fresh()
 B.start(state,task,start)
 const step=35*60000
 assert.equal(B.command(state.timer).edge,start+step)
 B.suspend(state,start+45000)
 assert.equal(B.command(state.timer).state,'paused')
 assert.equal(B.activeTime(state.timer,start+55000),45000)
 assert.equal(state.logs[key][0].until,1440)
 assert.equal(state.logs['2026-12-31'][0].until,.25)
 state.timer.since=start+65000
 assert.equal(B.command(state.timer).edge,start+step+20000)
 B.suspend(state,start+step+20000,true)
 const mins=Object.values(state.logs).flat().reduce((n,s)=>n+s.until-s.from,0)
 assert.ok(Math.abs(mins-35)<1e-8)
 assert.equal(state.timer,null)
})
test('short tasks survive closing and restarting in the same minute',()=>{
 const state=B.fresh()
 for(const n of [0,10000]){
   B.start(state,task,start+n)
   B.suspend(state,start+n+1000,true)
 }
 const rows=state.logs[key]
 assert.equal(rows.length,2)
 assert.notEqual(rows[0].id,rows[1].id)
})
test('conflicting offline edits and remote deletions require a choice',()=>{
 const state=B.fresh()
 const remote={rev:'r1',slots:[task]}
 B.merge(state,key,remote)
 const mine=[{...task,title:'本地修改'}]
 B.edit(state,key,mine)
 assert.equal(B.merge(state,key,remote),false)
 B.merge(state,key,{rev:'r2',slots:[]})
 assert.equal(state.days[key].slots,mine)
 assert.equal(state.days[key].conflict.rev,'r2')
 B.resolve(state,key,false)
 assert.deepEqual(state.days[key],{rev:'r2',dirty:true,slots:mine})
 B.merge(state,key,{rev:'r3',slots:[task]})
 B.resolve(state,key,true)
 assert.equal(state.days[key].slots[0].title,'阅读')
})
test('acknowledging a write never erases newer edits',()=>{
 const state=B.fresh()
 const sent=[task]
 B.edit(state,key,sent)
 B.edit(state,key,[])
 B.saved(state,key,sent,{rev:'changed'})
 assert.deepEqual(state.days[key],{rev:'changed',slots:[],dirty:true})
 B.saved(state,key,[],{rev:'deleted'})
 assert.equal(state.days[key].dirty,false)
})
test('focus messages carry no labels or notification text',()=>{
 const state=B.fresh()
 B.start(state,task,start)
 assert.deepEqual(Object.keys(B.command(state.timer)).sort(),['edge','minutes','session','state'])
 assert.equal(B.command(state.timer,true).state,'stopped')
})
test('pairing only uses HTTPS origins',()=>{
 const {profileOf}=require('../app/transport.cjs')
 for(const url of ['http://local','https://a/b','https://user@host','file:///a']){
   assert.throws(()=>profileOf(JSON.stringify({url,token:'x'.repeat(43)})))
 }
})
