const {contextBridge,ipcRenderer} = require('electron')
contextBridge.exposeInMainWorld('desktop',{
  load:()=>ipcRenderer.invoke('load'),
  save:data=>ipcRenderer.sendSync('save',data),
  pair:source=>ipcRenderer.invoke('pair',source),
  linkReady:()=>ipcRenderer.send('link-ready'),
  copyLink:()=>ipcRenderer.invoke('copy-link'),
  showCode:()=>ipcRenderer.invoke('show-code'),
  codeStatus:()=>ipcRenderer.invoke('code-status'),
  hideCode:()=>ipcRenderer.send('hide-code'),
  unpair:()=>ipcRenderer.invoke('unpair'),
  exchange:(route,body,tag)=>ipcRenderer.invoke('exchange',route,body,tag),
  compact:on=>ipcRenderer.invoke('compact',on),
  status:info=>ipcRenderer.send('status',info),
  quitReady:()=>ipcRenderer.send('quit-ready'),
  onAction:callback=>ipcRenderer.on('action',(_,action)=>callback(action))
})
