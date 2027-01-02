// Bundled by window.py only in an isolated test build.
(async()=>{
 const wait=ms=>new Promise(r=>setTimeout(r,ms))
 const call=window.__TAURI__.core.invoke
 async function until(what,ok){
   for(let i=0;i<100;i++){if(ok())return;await wait(50)}
   throw Error(what)
 }
 let lastError=''
 window.addEventListener('error',e=>{lastError=e.message+' '+e.lineno})
 const check=(ok,name)=>{if(!ok)throw Error(name+' '+lastError)}
 const click=key=>q('[data-do='+key+']').click()
 try{
   await until('load',()=>document.querySelector('.lane'))
   const initial=await call('load')
   if(initial.view?.week||week){
     check(q('#next-step').textContent.includes('继续读第三章'),'restored note')
     check(week&&prefs.timer?.since!=null&&prefs.queue.length===1,'reopen')
     check(fields.subject.value==='草稿'&&!form.hidden,'draft')
     if(initial.platform==='macos')check(prefs.desktop_widget==='medium','restore desktop card')
     click('close')
     click('stop')
     await until('stop',()=>prefs.timer===null)
     check(Object.values(prefs.logs).flat().length>0,'log')
     await call('result',{message:'ok'})
     return
   }
   await until('open from summary banner',()=>inbox.open&&q('.brief-list article'))
   check(q('.brief-list .body').textContent.includes('<b>示例</b>')&&!q('.brief-list b'),'render plain text')
   check(q('.inbox').classList.contains('unread'),'unread')
   click('read-all')
   await writes
   check(!q('.inbox').classList.contains('unread'),'mark read')
   q('#briefs .convert').click()
   check(fields.subject.value==='组会'&&fields.ondate.value===Book.date(today()+1),'proposal')
   check(fields.begin.value==='15:00'&&fields.finish.value==='15:30','time')
   check(fields.fixed.checked,'appointment protected')
   click('close')
   check(list(today()+1,0).length===0,'cancel has no side effects')
   click('briefs')
   q('#briefs .convert').click()
   fields.subject.value='组会 · 第三会议室'
   click('save')
   await writes
   check(day===today()+1&&list(day,0)[0]?.title==='组会 · 第三会议室','reviewed meeting')
   click('briefs')
   check(q('#briefs .convert').textContent==='查看日程','prevent duplicates')
   q('#briefs .later').click()
   check(draft?.idea==='msg-prep'&&draft.type===2&&fields.subject.value==='带上实验记录','task draft '+JSON.stringify(draft))
   check(form.checkValidity(),'invalid task field '+form.querySelector(':invalid')?.name)
   click('save');await writes
   check(prefs.queue.find(t=>t.id==='msg-prep')?.title==='带上实验记录','saved task '+JSON.stringify([prefs.queue,draft,q('.err').textContent]))
   click('briefs')
   q('#briefs .idea-row:last-child .convert').click()
   fields.ondate.value=Book.date(today()+1)
   fields.begin.value='15:15';fields.finish.value='16:00'
   click('save')
   check(q('.err').textContent==='这段时间已有安排'&&list(day,0).length===1,'avoid overlap')
   fields.begin.value='14:30';fields.finish.value='15:00'
   click('save');await writes
   check(prefs.queue.length===0&&list(day,0).length===2,'scheduled task removed from queue')
   click('review');check(workday.open&&q('.metric').textContent.includes('计划'),'review')
   click('hide-workday')
   click('today')
   check(root.querySelectorAll('.lane').length===2,'daily layout')
   check(getComputedStyle(frame).backgroundColor!=='rgba(0, 0, 0, 0)','theme')
   const mac=initial.platform==='macos'
   check(q('#desktop-card').hidden!==mac,'desktop card platform')
   if(mac)check(!q('.top').getClientRects().length,'only one toolbar')
   // Exercise the Windows keyboard path in the same renderer even on a Mac build.
   root.classList.remove('toolbar')
   root.dataset.platform='windows'
   const key=(key,options={})=>window.dispatchEvent(new KeyboardEvent('keydown',{key,bubbles:true,...options}))
   key('2',{ctrlKey:true})
   check(week&&root.querySelectorAll('.lane').length===7,'Ctrl+2')
   key('1',{ctrlKey:true})
   check(!week&&root.querySelectorAll('.lane').length===2,'Ctrl+1')
   q('.top [data-do=today]').focus()
   key('F6')
   check(document.activeElement===chart,'F6 to timeline')
   key('F6')
   check(document.activeElement===q('.foot [data-do=pause]'),'F6 to timer')
   key('F6',{shiftKey:true})
   check(document.activeElement===chart,'Shift+F6')
   root.dataset.platform=initial.platform
   root.classList.toggle('toolbar',mac)
   click('add')
   fields.subject.value='阅读';fields.begin.value='09:15';fields.finish.value='10:45'
   click('save')
   await writes
   check(q('.lane .block')?.textContent.includes('阅读'),'saved plan')
   // Exercise the same pointer path as a touch drag without OS input.
   chart.scrollTop=8*prefs.spacing
   const lane=q('.lane')
   const rect=lane.getBoundingClientRect()
   function pointer(node,kind,hour){
     node.dispatchEvent(new PointerEvent(kind,{bubbles:true,pointerType:'touch',pointerId:3,
       clientX:rect.x+45,clientY:rect.y+hour*prefs.spacing,button:0}))
   }
   pointer(lane,'pointerdown',11.5)
   pointer(window,'pointermove',12.5)
   pointer(window,'pointerup',12.5)
   check(fields.begin.value==='11:30'&&fields.finish.value==='12:30','drag selection')
   fields.subject.value='午休';await wait(90);click('save');await writes
   const moved=q('.lane').querySelectorAll('.block')[1]
   pointer(moved,'pointerdown',12)
   pointer(window,'pointermove',12.25)
   pointer(window,'pointerup',12.25)
   await wait(100);await writes
   check(list(day,0).find(s=>s.title==='午休').from===705,'move')
   click('queue');fields.subject.value='整理资料';click('save');await writes
   click('week')
   check(root.querySelectorAll('.lane').length===7,'week')
   click('day')
   await until('loopback sync',()=>cloud==='计划已同步')
   click('settings')
   q('#receive_briefs').click()
   await writes
   check((await call('load')).briefs.length===0&&q('#banner-setting').hidden,'opt out')
   q('#receive_briefs').click()
   await writes
   if(mac){
     const pick=q('#desktop_widget')
     for(const size of ['small','off','medium']){
       pick.value=size
       pick.dispatchEvent(new Event('change'))
       await writes
       check((await call('load')).data.desktop_widget===size,'desktop card '+size)
     }
   }
   click('show-code')
   await until('qr',()=>scan.open&&!canvas.hidden&&canvas.width>0)
   const first=canvas.toDataURL()
   q('#scan button.softbtn').click()
   await until('new qr',()=>!canvas.hidden&&canvas.width>0&&canvas.toDataURL()!==first)
   click('hide-code')
   await until('hide qr',()=>!scan.open&&canvas.width===0)
   q('#link').click();q('#period').value=25
   q('#period').dispatchEvent(new Event('change'));await writes
   check((await call('load')).data.period===25,'period')
   check((await call('load')).data.link===false,'link')
   click('close')
   q('.block').click();click('start')
   await until('start',()=>prefs.timer?.title==='阅读')
   click('note')
   q('.work-body textarea').value='继续读第三章'
   q('.work-actions .solid').click()
   await writes
   check(q('#next-step').textContent.includes('继续读第三章'),'resume note')
   click('pause')
   await until('pause',()=>prefs.timer?.since===null)
   click('compact');await until('mini',()=>zoom)
   click('compact');await until('full',()=>!zoom)
   click('pause');await until('resume',()=>prefs.timer?.since!=null)
   click('week');click('add');fields.subject.value='草稿'
   await call('close_main')
 }catch(err){await call('result',{message:String(err)+' '+(err.stack||'')})}
})()
