const {X509Certificate} = require('node:crypto')
const tls = require('node:tls')
const {profileOf,request,validOrigin} = require('./transport.cjs')
const qr = require('./qrcode.cjs')

const ttl = 600
const prefix = 'stillbrief://pair#'
const fingerprint = cert => new X509Certificate(cert).fingerprint256.replaceAll(':','').toLowerCase()

function parseLink(text) {
  const match = /^stillbrief:\/\/pair\/?#([\w-]{1,1366})$/.exec(text.trim())
  if (!match) throw Error('请复制完整的息间配对链接')
  const data = JSON.parse(Buffer.from(match[1],'base64url').toString('utf8'))
  const {url,code,sha256} = data
  if (!validOrigin(url) || typeof code!=='string' || !/^[\w-]{43}$/.test(code) ||
      (sha256!==undefined && (typeof sha256!=='string' || !/^[0-9a-f]{64}$/.test(sha256))) ||
      Object.keys(data).length!==(sha256?3:2)) throw Error('配对链接格式有误')
  return data
}

// Read only the public leaf certificate on this connection. Never send the code
// until its fingerprint matches and a separate HTTPS request verifies the host.
function pinnedLeaf(url,pin) {
  const {hostname,port} = new URL(url)
  return new Promise((resolve,reject)=>{
    const socket = tls.connect({host:hostname,port:Number(port||443),rejectUnauthorized:false,
      signal:AbortSignal.timeout(7000)},()=>{
      const leaf = socket.getPeerX509Certificate()
      socket.destroy()
      if (!leaf || fingerprint(leaf.raw)!==pin) return reject(Error('服务器证书不匹配'))
      resolve(leaf.toString())
    })
    socket.on('error',reject)
  })
}

async function claim({url,code,sha256}) {
  const certificate = sha256 ? await pinnedLeaf(url,sha256) : undefined
  const {status,data} = await request({url,certificate},'pair/claim',{code})
  const profile = profileOf(JSON.stringify(data))
  if (status!==200 || profile.url!==url || ('certificate' in data)!==!!sha256 ||
      (sha256 && fingerprint(profile.certificate)!==sha256)) throw Error('服务器配对信息不匹配')
  return {url,token:profile.token,certificate}
}

// Only the QR pixels and countdown reach the renderer. Copy in the main process.
class Invite {
  async open(profile) {
    this.cancel()
    const current = this.current = {profile}
    const start = Date.now()
    const {data} = await request(profile,'pair',{action:'issue',ttl})
    if (!/^[\w-]{43}$/.test(data.code) || data.ttl!==ttl) throw Error('请更新同步服务')
    current.code = data.code
    if (this.current!==current) {
      this.revoke(current)
      return
    }
    const payload = {url:profile.url, code:data.code}
    if (profile.certificate) payload.sha256 = fingerprint(profile.certificate)
    current.text = JSON.stringify(payload)
    current.expires = start+ttl*1000
    const image = qr(0,'M')
    image.addData('stillbrief:pair:1:'+current.text)
    image.make()
    const axis = [...Array(image.getModuleCount()).keys()]
    return {pixels:axis.map(y=>axis.map(x=>image.isDark(y,x))), expires:current.expires}
  }
  copy(clipboard) {
    const current=this.current
    if(!current?.text || Date.now()>=current.expires) return false
    clipboard.writeText(prefix+Buffer.from(current.text).toString('base64url'))
    current.copied=true
    return true
  }
  async status() {
    if (!this.current?.code) return 'expired'
    const {profile,code} = this.current
    return (await request(profile,'pair',{action:'status',code})).data.state
  }
  revoke({profile,code}) {
    if (code) request(profile,'pair',{action:'cancel',code}).catch(()=>{})
  }
  hide() {
    if(!this.current?.copied) this.cancel()
  }
  cancel() {
    if (this.current) this.revoke(this.current)
    this.current = null
  }
}
module.exports = {Invite,parseLink,claim}
