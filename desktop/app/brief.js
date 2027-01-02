const {invoke}=window.__TAURI__.core
let closed=false
function dismiss(open=false){
  if(closed)return
  closed=true
  invoke('dismiss_brief',{open})
}
document.getElementById('open').onclick=()=>dismiss(true)
document.getElementById('dismiss').onclick=()=>dismiss()
document.onkeydown=event=>{if(event.key==='Escape')dismiss()}
invoke('brief_banner').then(({brief,theme})=>{
  if(!brief)return dismiss()
  document.documentElement.style.colorScheme=theme==='auto'?'light dark':theme
  document.querySelector('b').textContent=brief.text
}).catch(()=>dismiss())
setTimeout(dismiss,9500)
