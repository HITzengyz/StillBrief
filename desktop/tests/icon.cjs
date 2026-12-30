// Export the Android vector at desktop icon sizes.
const {app,BrowserWindow}=require('electron')
const fs=require('node:fs')
app.whenReady().then(async()=>{
  const win=new BrowserWindow({show:false})
  await win.loadURL('about:blank')
  const data=await win.webContents.executeJavaScript('('+render.toString()+')()')
  fs.writeFileSync(__dirname+'/../app/icon.png',Buffer.from(data.split(',')[1],'base64'))
  app.quit()
})
function render(){
  const canvas=document.createElement('canvas')
  canvas.width=canvas.height=1024
  const c=canvas.getContext('2d')
  c.scale(1024/108,1024/108)
  const gradient=c.createLinearGradient(8,2,80,108)
  gradient.addColorStop(0,'#11C5FF')
  gradient.addColorStop(.5,'#1689FF')
  gradient.addColorStop(1,'#275DEB')
  c.fillStyle=gradient
  c.roundRect(0,0,108,108,25)
  c.fill()
  c.fillStyle='white'
  c.fill(new Path2D('M52,24A31,31 0,1 0,52 86A31,31 0,1 0,52 24Z M40,43a4,4 0,0 1,8 0v24a4,4 0,0 1,-8 0Z M56,43a4,4 0,0 1,8 0v24a4,4 0,0 1,-8 0Z'),'evenodd')
  for(const [size,fill] of [[12,'#146FEA'],[9,'#84F2FF']]){
    c.beginPath()
    c.arc(79,28,size,0,Math.PI*2)
    c.fillStyle=fill
    c.fill()
  }
  return canvas.toDataURL()
}
