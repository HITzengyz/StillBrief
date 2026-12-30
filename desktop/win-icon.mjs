import fs from 'node:fs'
import {NtExecutable,NtExecutableResource,Data,Resource} from 'resedit'

const exe=NtExecutable.from(fs.readFileSync('electron.exe'),{ignoreCert:true})
const res=NtExecutableResource.from(exe)
const icons=Data.IconFile.from(fs.readFileSync('icon.ico')).icons.map(i=>i.data)
for(const {id,lang} of Resource.IconGroupEntry.fromEntries(res.entries))
  Resource.IconGroupEntry.replaceIconsForResource(res.entries,id,lang,icons)
for(const vi of Resource.VersionInfo.fromEntries(res.entries)){
  vi.setFileVersion(1,0,0,0,1033)
  vi.setProductVersion(1,0,0,0,1033)
  vi.setStringValues({lang:1033,codepage:1200},{
    FileDescription:'StillBrief',ProductName:'StillBrief',OriginalFilename:'StillBrief.exe',
    InternalName:'StillBrief',CompanyName:'StillBrief'
  })
  vi.outputToResourceEntries(res.entries)
}
res.outputResource(exe)
const image=Buffer.from(exe.generate())
const verify=NtExecutableResource.from(NtExecutable.from(image))
if(!Resource.IconGroupEntry.fromEntries(verify.entries).length ||
   !image.includes(Buffer.from('StillBrief.exe','utf16le')))throw Error('Missing icon or name')
fs.writeFileSync('StillBrief.exe',image)
