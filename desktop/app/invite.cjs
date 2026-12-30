const { X509Certificate } = require('node:crypto')
const { request } = require('./transport.cjs')
const qr = require('./qrcode.cjs')

function matrix(profile, code) {
  const data = {url:profile.url, code}
  if (profile.certificate)
    data.sha256 = new X509Certificate(profile.certificate).fingerprint256.replaceAll(':','').toLowerCase()
  const image = qr(0, 'M')
  image.addData('stillbrief:pair:1:'+JSON.stringify(data))
  image.make()
  const positions = Array.from({length:image.getModuleCount()}, (_,i)=>i)
  return positions.map(y=>positions.map(x=>image.isDark(y,x)))
}

// Keep the server token in the main process. Only pixels and expiry reach the UI.
class Invite {
  async open(profile) {
    this.cancel()
    const current = this.current = {profile}
    const start = Date.now()
    const {data} = await request(profile,'pair',{action:'issue'})
    if (!/^[\w-]{43}$/.test(data.code) || data.ttl!==120) throw Error('请更新同步服务')
    current.code = data.code
    if (this.current !== current) {
      this.revoke(current)
      return
    }
    return {pixels:matrix(profile,data.code), expires:start+data.ttl*1000}
  }
  async status() {
    if (!this.current?.code) return 'expired'
    const {profile,code} = this.current
    return (await request(profile,'pair',{action:'status',code})).data.state
  }
  revoke({profile,code}) {
    // During disconnection the server still enforces the two-minute deadline.
    if (code) request(profile,'pair',{action:'cancel',code}).catch(()=>{})
  }
  cancel() {
    if (this.current) this.revoke(this.current)
    this.current = null
  }
}
module.exports = {Invite}
