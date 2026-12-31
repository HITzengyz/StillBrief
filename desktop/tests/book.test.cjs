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
