// One-time upgrade for an already paired Electron desktop. No renderer, network,
// clipboard, command-line secrets or plaintext credential files.
const {app,safeStorage}=require('electron')
const {spawnSync}=require('node:child_process')
const fs=require('node:fs')
const path=require('node:path')
app.setName('StillBrief')
const dir=path.join(app.getPath('appData'),'StillBrief')
app.setPath('userData',dir)
app.whenReady().then(()=>{
  const target=path.resolve(process.argv[2]||'')
  if(path.basename(target)!==(process.platform==='win32'?'StillBrief.exe':'StillBrief'))
    throw Error('target')
  if(fs.existsSync(path.join(dir,'pair.tauri')))throw Error('existing')
  if(!safeStorage.isEncryptionAvailable())throw Error('storage')
  const input=Buffer.from(safeStorage.decryptString(fs.readFileSync(path.join(dir,'pair.bin'))),'utf8')
  try{
    const child=spawnSync(target,['--import-electron-pair'],{input,stdio:['pipe','ignore','ignore'],windowsHide:true})
    if(child.status!==0)throw Error('import')
  }finally{input.fill(0)}
  console.log('配对已迁移，旧版文件已保留。')
  app.exit(0)
}).catch(error=>{
  const known={target:'请指定新版息间的可执行文件。',existing:'已存在新版凭据，未覆盖。',storage:'无法访问系统凭据。',import:'新版未能导入配对。'}
  console.error(known[error.message]||'无法读取旧版凭据，请使用已配对设备重新配对。')
  app.exit(1)
})
