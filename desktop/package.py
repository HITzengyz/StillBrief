"""Run on macOS with Python 3.9+, command line tools and a verified Electron cache."""
from pathlib import Path
from tempfile import TemporaryDirectory
import hashlib
import json
import plistlib
import shutil
import struct
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parent
CACHE, OUT = (Path(x).resolve() for x in sys.argv[1:3])
VERSION = json.loads((ROOT/'app/package.json').read_text())['version']
ELECTRON = "45.8.3"
# A local pairing file or schedule must never end up in a distribution.
APP_FILES = ('book.js', 'icon.png', 'index.html', 'main.cjs', 'package.json',
             'preload.cjs', 'qrcode.cjs', 'invite.cjs', 'style.css', 'transport.cjs', 'ui.js')
OUT.mkdir(exist_ok=True, parents=True)


def run(*args, **kwargs):
    subprocess.run(args, check=True, **kwargs)


def runtime(platform):
    filename = 'electron-v'+ELECTRON+'-'+platform+'.zip'
    path = CACHE/filename
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    if digest+' *'+filename not in (CACHE/'sums').read_text().splitlines():
        raise ValueError('Checksum mismatch for '+filename)
    return path


def resource_images(temp):
    iconset = temp/'StillBrief.iconset'
    iconset.mkdir()
    sizes = [16, 32, 64, 128, 256]
    offset = 6+len(sizes)*16
    icons = b''
    header = struct.pack('<HHH', 0, 1, len(sizes))
    for n in [16, 32, 128, 256, 512]:
        for scale in (1, 2):
            size = n*scale
            png = iconset/('icon_'+str(n)+'x'+str(n)+('@2x' if scale == 2 else '')+'.png')
            run('sips', '-z', str(size), str(size), ROOT/'app/icon.png', '--out', png, stdout=subprocess.DEVNULL)
            if size in sizes:
                sizes.remove(size)
                data = png.read_bytes()
                header += struct.pack('<BBBBHHII', size%256, size%256, 0, 0, 1, 32, len(data), offset)
                offset += len(data)
                icons += data
    (temp/'icon.ico').write_bytes(header+icons)
    run('iconutil', '-c', 'icns', iconset, '-o', temp/'icon.icns')


def windows(temp):
    output = OUT/('StillBrief-'+VERSION+'-Windows-x64.zip')
    with zipfile.ZipFile(runtime('win32-x64')) as base:
        base.extract('electron.exe', temp)
        shutil.copy(ROOT/'win-icon.mjs',temp)
        run('node', 'win-icon.mjs', cwd=temp)
        with zipfile.ZipFile(output,'w',zipfile.ZIP_DEFLATED,compresslevel=5) as dest:
            for name in base.namelist():
                if name not in ('electron.exe','resources/default_app.asar'):
                    dest.writestr('StillBrief/'+name,base.read(name))
            dest.write(temp/'StillBrief.exe','StillBrief/StillBrief.exe')
            for name in APP_FILES:
                dest.write(ROOT/'app'/name,'StillBrief/resources/app/'+name)
            dest.write(ROOT.parent/'LICENSE','StillBrief/LICENSE-StillBrief')
    with zipfile.ZipFile(output) as archive:
        if archive.testzip():
            raise ValueError('Corrupt archive')
        with archive.open('StillBrief/StillBrief.exe') as fp:
            pe = fp.read(4096)
            at = struct.unpack_from('<I', pe, 60)[0]
            if pe[at:at+6] != b'PE\x00\x00\x64\x86':
                raise ValueError('Invalid Windows x64 executable')
    print(output, flush=True)


def mac(temp, arch):
    folder = temp/arch
    run('ditto','-x','-k',runtime('darwin-'+('x64' if arch=='x86_64' else arch)),folder)
    bundle = folder/'StillBrief.app'
    (folder/'Electron.app').rename(bundle)
    contents = bundle/'Contents'
    (contents/'MacOS/Electron').rename(contents/'MacOS/StillBrief')
    res = contents/'Resources'
    (res/'default_app.asar').unlink()
    (res/'app').mkdir()
    for name in APP_FILES:
        shutil.copy(ROOT/'app'/name,res/'app'/name)
    for name in ('LICENSE','LICENSES.chromium.html'):
        shutil.copy(folder/name,res/name)
    shutil.copy(ROOT.parent/'LICENSE',res/'LICENSE-StillBrief')
    plist = contents/'Info.plist'
    info = plistlib.loads(plist.read_bytes())
    info.pop('ElectronAsarIntegrity',None)
    info.update(CFBundleDisplayName='StillBrief',CFBundleName='StillBrief',CFBundleExecutable='StillBrief',
                CFBundleIdentifier='com.focusinbox.stillbrief', CFBundleShortVersionString=VERSION,CFBundleVersion=VERSION,
                CFBundleURLTypes=[dict(CFBundleURLName='StillBrief Pair',CFBundleURLSchemes=['stillbrief'])],
                LSApplicationCategoryType='public.app-category.productivity')
    plist.write_bytes(plistlib.dumps(info))
    shutil.copy(temp/'icon.icns',res/info['CFBundleIconFile'])
    run('codesign','--force','--deep','--sign','-',bundle)
    run('codesign','--verify','--deep','--strict',bundle)
    run('lipo',contents/'MacOS/StillBrief','-verify_arch',arch)
    output = OUT/('StillBrief-'+VERSION+'-macOS-'+('AppleSilicon' if arch=='arm64' else 'Intel')+'.zip')
    run('ditto','-c','-k','--keepParent',bundle,output)
    print(output, flush=True)


with TemporaryDirectory(dir=CACHE) as build:
    temp = Path(build)
    resource_images(temp)
    for target in sys.argv[3:] or ['win32-x64','arm64','x86_64']:
        if target == 'win32-x64':
            windows(temp)
        else:
            mac(temp,target)
