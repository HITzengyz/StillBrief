const https = require('node:https')

function validOrigin(url) {
  const origin = new URL(url)
  return origin.protocol==='https:' && origin.origin===url && origin.port!=='0'
}

function profileOf(text) {
  const {url,token,certificate} = JSON.parse(text)
  if (!validOrigin(url) || typeof token !== 'string' ||
      !/^[\w-]{40,64}$/.test(token) || (certificate && typeof certificate !== 'string'))
    throw Error('配对文件格式有误')
  return {url,token,certificate}
}

function request(profile,route,body,tag) {
  if (!profile || !['plans','focus','pair','pair/claim'].includes(route)) throw Error('尚未配对')
  const payload = body ? Buffer.from(JSON.stringify(body)) : null
  const claim = route==='pair/claim'
  const headers = claim ? {} : {Authorization:'Bearer '+profile.token}
  if (payload) Object.assign(headers,{'Content-Type':'application/json','Content-Length':payload.length})
  if (tag) headers['If-None-Match'] = tag
  return new Promise((resolve,reject)=>{
    const req = https.request(profile.url+'/api/'+route,{
      headers, method:payload?'POST':'GET', ca:profile.certificate || undefined,
      allowPartialTrustChain:!!profile.certificate, signal:AbortSignal.timeout(12000)
    },res=>{
      const chunks = []
      let size = 0
      res.on('error',reject)
      res.on('data',chunk=>{
        if ((size+=chunk.length)>(claim?16384:8*1024*1024)) res.destroy(Error('同步数据过大'))
        else chunks.push(chunk)
      })
      res.on('end',()=>{
        const status = res.statusCode
        if (status===304) return resolve({status})
        if (status!==200 && status!==409) return reject(Error(
          status===410&&claim?'链接已使用或失效，请重新生成':
          status===401?'配对已失效':
          status===404||(status===400 && route==='pair' && body?.action==='issue')?'请更新同步服务':'服务返回 '+status))
        try {
          resolve({status, data:JSON.parse(Buffer.concat(chunks).toString()),tag:res.headers.etag})
        } catch { reject(Error('同步数据格式异常')) }
      })
    })
    req.on('error',reject)
    req.end(payload)
  })
}
module.exports = {profileOf,request,validOrigin}
