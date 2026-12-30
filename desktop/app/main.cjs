const {app, BrowserWindow, Menu, Tray, ipcMain, nativeImage, safeStorage, dialog, powerMonitor, clipboard} = require('electron')
const path = require('node:path')
const fs = require('node:fs')
const {profileOf,request} = require('./transport.cjs')
const {Invite,parseLink,claim} = require('./invite.cjs')
const invite = new Invite()
const mac = process.platform==='darwin'
// Keep protocol arguments in the main process, including during cold start.
let pendingLink, ready=false
function receiveLink(url) {
  if (!url?.startsWith('stillbrief:')) return
  pendingLink=url
  if (ready) send('open-link')
}
function linkArg(args) { return args.find(arg=>arg.startsWith('stillbrief:')) }
app.setName('StillBrief')
if (!app.requestSingleInstanceLock()) app.quit()
else {
  app.on('open-url',(event,url)=>{event.preventDefault();show();receiveLink(url)})
  app.on('second-instance',(_,args)=>{show();receiveLink(linkArg(args))})
  receiveLink(linkArg(process.argv))
  ipcMain.on('link-ready',()=>{ready=true;if(pendingLink)send('open-link')})
  app.on('activate',show)
  app.on('before-quit',event=>{
    if (!quitting && win && !win.isDestroyed()) {
      event.preventDefault()
      quitting=true
      send('quit')
      setTimeout(()=>app.quit(),3000).unref()
    }
  })
  app.whenReady().then(launch)
}
let win, tray, quitting=false, normal, profile
function show() {
  if (!win) return
  if (win.isMinimized()) win.restore()
  win.show()
  win.focus()
}
function send(key) { win.webContents.send('action',key) }
let previousState
function update({title='',count='',state='idle'}={}) {
  tray.setToolTip('息间'+(title?' · '+title+' '+count:''))
  if (mac) tray.setTitle(count,{fontType:'monospacedDigit'})
  if (state===previousState) return
  previousState=state
  tray.setContextMenu(Menu.buildFromTemplate([
    {label:'显示息间',click:show},
    {label:state==='idle'?'开始专注':state==='paused'?'继续':'暂停',click:()=>send('pause')},
    {label:'结束专注',enabled:state!=='idle',click:()=>send('stop')},
    {type:'separator'}, {label:'退出息间',role:'quit'}
  ]))
}

function launch() {
  if(process.platform==='win32' && app.isPackaged) app.setAsDefaultProtocolClient('stillbrief')
  const dir = app.getPath('userData')
  const file = path.join(dir,'schedule.json')
  const secret = path.join(dir,'pair.bin')
  function write(target,data) {
    fs.writeFileSync(target+'.new', data, {mode:0o600,flush:true})
    fs.renameSync(target+'.new',target)
  }
  let pairError = false
  if (fs.existsSync(secret)) {
    try {profile=profileOf(safeStorage.decryptString(fs.readFileSync(secret)))}
    catch {pairError=true}
  }
  const icon = nativeImage.createFromPath(path.join(__dirname,'icon.png'))
  win = new BrowserWindow({width:1192,height:820,minWidth:760,minHeight:520,show:false,
    title:'息间 · StillBrief',icon,autoHideMenuBar:true,
    webPreferences:{contextIsolation:true,sandbox:true,nodeIntegration:false,backgroundThrottling:false,
      preload:path.join(__dirname,'preload.cjs')}})
  win.webContents.setWindowOpenHandler(()=>({action:'deny'}))
  win.webContents.on('will-navigate',e=>e.preventDefault())
  win.webContents.session.setPermissionRequestHandler((_,perm,answer)=>answer(false))
  win.on('close',e=>{if(!quitting){e.preventDefault();win.hide()}})
  win.once('ready-to-show',show)
  tray = new Tray(icon.resize({width:18,height:18}))
  if (!mac) tray.on('double-click',show)
  update()
  Menu.setApplicationMenu(Menu.buildFromTemplate([
    ...(mac?[{role:'appMenu'}]:[]),{role:'editMenu'},
    {label:'日程',submenu:[
      {label:'新建计划',accelerator:'CmdOrCtrl+N',click:()=>{show();send('add')}},
      {label:'今天',accelerator:'CmdOrCtrl+T',click:()=>send('today')},
      {label:'设置',accelerator:'CmdOrCtrl+,',click:()=>{show();send('settings')}},
      {label:'隐藏窗口',accelerator:'CmdOrCtrl+W',click:()=>win.hide()},
      {label:'退出',accelerator:'CmdOrCtrl+Q',click:()=>app.quit()}
    ]},{role:'windowMenu'}
  ]))
  powerMonitor.on('resume',()=>send('wake'))
  ipcMain.handle('load',()=>({
    data:fs.existsSync(file)?JSON.parse(fs.readFileSync(file,'utf8')):null,
    origin:profile?.url,pairError
  }))
  ipcMain.on('save',(event,data)=>{
    try {write(file,JSON.stringify(data));event.returnValue=true}
    catch {event.returnValue=false}
  })
  ipcMain.on('quit-ready',()=>{if(quitting)app.quit()})
  ipcMain.on('status',(_,info)=>update(info))
  async function pickProfile(){
    const picked=await dialog.showOpenDialog(win,{title:'选择 StillBrief-pair.json',
      properties:['openFile'],filters:[{name:'配对文件',extensions:['json']}]})
    if (picked.canceled) return
    const file=picked.filePaths[0]
    if (fs.statSync(file).size>32768) throw Error('文件过大')
    return profileOf(fs.readFileSync(file,'utf8'))
  }
  ipcMain.handle('pair',async(_,source)=>{
    if (profile) return {error:'已连接服务器，请先断开配对'}
    let invitation
    if(source==='paste-link'||source==='open-link'){
      const text=source==='paste-link'?clipboard.readText():pendingLink
      if(source==='open-link')pendingLink=undefined
      try { invitation=parseLink(text||'') }
      catch { return {error:'请复制完整的息间配对链接'} }
    }
    const target=invitation||await pickProfile()
    if(!target)return
    const {response}=await dialog.showMessageBox(win,{
      type:'question',buttons:['开始同步','取消'],defaultId:0,cancelId:1,
      message:'连接到 '+target.url+'？',
      detail:'所有日期的计划会双向同步。专注联动开启时，手机会跟随电脑计时。'
    })
    if (response!==0) return
    let next=target
    if(invitation){
      try { next=await claim(invitation) }
      catch(e){return {error:['链接已使用或失效，请重新生成','服务器证书不匹配','请更新同步服务'].includes(e.message)
        ?e.message:'配对失败，请检查网络和服务器地址后重试'}}
    }
    const result=await request(next,'plans')
    if (result.status!==200||!result.data.days) throw Error('请核对服务器')
    write(secret,safeStorage.encryptString(JSON.stringify(next)))
    profile=next
    pairError=false
    return {url:profile.url}
  })
  win.on('hide',()=>{invite.hide();send('hide-code')})
  app.on('before-quit',()=>invite.hide())
  ipcMain.handle('show-code',async()=>{
    try { return await invite.open(profile) }
    catch (e) { return {error:['配对已失效','请更新同步服务'].includes(e.message)?e.message:'连接失败，请检查网络后重试'} }
  })
  ipcMain.handle('code-status',()=>invite.status())
  ipcMain.handle('copy-link',()=>invite.copy(clipboard))
  ipcMain.on('hide-code',()=>invite.hide())
  ipcMain.handle('unpair',()=>{
    invite.cancel()
    if (fs.existsSync(secret)) fs.unlinkSync(secret)
    profile=undefined
    pairError=false
  })
  ipcMain.handle('exchange',(_,route,body,tag)=>{
    if (route!=='focus' && route!=='plans') throw Error('未知操作')
    return request(profile,route,body,tag)
  })
  ipcMain.handle('compact',(_,on)=>{
    if (on && !normal) {
      if (win.isFullScreen()) return false
      normal=win.getNormalBounds()
      if(win.isMaximized()) win.unmaximize()
      win.setMinimumSize(465,78)
      win.setContentSize(515,82)
      win.setAlwaysOnTop(true)
      win.setResizable(false)
    } else if (!on && normal) {
      win.setResizable(true)
      win.setAlwaysOnTop(false)
      win.setMinimumSize(760,520)
      win.setBounds(normal)
      normal=null
    }
    return !!normal
  })
  win.loadFile(path.join(__dirname,'index.html'))
}
