"""Package cargo release builds from the three supported targets on macOS."""
import json
import os
import plistlib
import re
import shutil
import subprocess
import sys
import zipfile
from tempfile import TemporaryDirectory
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SRC = ROOT / "src-tauri"
VERSION = re.search(r'^version = "([^"]+)"', (SRC/"Cargo.toml").read_text(), re.M)[1]
CONFIG = json.loads((SRC/"tauri.conf.json").read_text())
OUT = Path(sys.argv[1]).resolve()
OUT.mkdir(exist_ok=True, parents=True)

def run(*args):
    subprocess.run(args, check=True)

def notices(target, dest):
    """Ship the runtime dependencies' own license texts with each binary."""
    meta = json.loads(subprocess.check_output(
        ["cargo","metadata","--locked","--offline","--format-version","1","--filter-platform",target], cwd=SRC))
    packages = {p["id"]:p for p in meta["packages"]}
    nodes = {n["id"]:n for n in meta["resolve"]["nodes"]}
    remaining, seen = [meta["resolve"]["root"]], set()
    with dest.open("w", encoding="utf-8") as out:
        out.write((ROOT.parent/"THIRD_PARTY_NOTICES").read_text())
        while remaining:
            id = remaining.pop()
            if id in seen:
                continue
            seen.add(id)
            p = packages[id]
            remaining.extend(dep["pkg"] for dep in nodes[id]["deps"] if any(
                k["kind"] is None for k in dep["dep_kinds"]))
            out.write(f"\n\n{p['name']} {p['version']} ({p['license']})\n")
            d = Path(p["manifest_path"]).parent
            for f in sorted(d.iterdir()):
                if f.is_file() and f.name.upper().startswith(("COPYING","LICENSE","NOTICE")):
                    out.write(f.read_text(errors="replace"))

def sign_macos(bundle, info, arch):
    """Optional WidgetKit distribution. Ad hoc builds keep the in-app desktop card."""
    identity = os.environ.get("STILLBRIEF_MAC_IDENTITY")
    team = os.environ.get("STILLBRIEF_MAC_TEAM")
    contents = bundle/"Contents"
    if not identity and not team:
        (contents/"Info.plist").write_bytes(plistlib.dumps(info))
        run("codesign","--force","--sign","-",bundle)
        return
    if not identity or identity == "-" or not re.fullmatch(r"[A-Z0-9]{10}", team or ""):
        raise ValueError("Set STILLBRIEF_MAC_IDENTITY and the matching ten-character STILLBRIEF_MAC_TEAM")

    group = team + "." + info["CFBundleIdentifier"]
    info["StillBriefGroup"] = group
    (contents/"Info.plist").write_bytes(plistlib.dumps(info))
    extension = contents/"PlugIns"/"StillBriefToday.appex"
    exe = extension/"Contents"/"MacOS"/"StillBriefToday"
    exe.parent.mkdir(parents=True)
    minimum = info["LSMinimumSystemVersion"]
    run("xcrun","--sdk","macosx","swiftc","-target",arch+"-apple-macosx"+minimum,
        "-parse-as-library","-application-extension","-O",SRC/"macos/Surface.swift",SRC/"macos/Widget.swift",
        "-o",exe,"-Xlinker","-e","-Xlinker","_NSExtensionMain")
    widget = dict(CFBundleName="StillBriefToday",CFBundleDisplayName="息间",CFBundleExecutable=exe.name,
        CFBundleIdentifier=info["CFBundleIdentifier"]+".today",CFBundleShortVersionString=VERSION,
        CFBundleVersion=VERSION,CFBundlePackageType="XPC!",LSMinimumSystemVersion=minimum,
        StillBriefGroup=group,NSExtension={"NSExtensionPointIdentifier":"com.apple.widgetkit-extension"})
    (extension/"Contents"/"Info.plist").write_bytes(plistlib.dumps(widget))
    for item in (extension, bundle):
        entitlements = {"com.apple.security.application-groups":[group]}
        if item == extension:
            entitlements["com.apple.security.app-sandbox"] = True
        path = bundle.parent/(item.name+".plist")
        path.write_bytes(plistlib.dumps(entitlements))
        run("codesign","--force","--sign",identity,"--options","runtime","--entitlements",path,item)
        detail = subprocess.check_output(["codesign","-dv","--verbose=4",item],stderr=subprocess.STDOUT,text=True)
        if "TeamIdentifier="+team not in detail.splitlines():
            raise ValueError("The signing identity does not match STILLBRIEF_MAC_TEAM")

def archive(temp, target):
    build = SRC/"target"/target/"release"
    if target == "aarch64-apple-darwin" and not (build/"StillBrief").exists():
        build = SRC/"target/release"
    if target.endswith("windows-gnu"):
        product = temp/"StillBrief"
        product.mkdir()
        shutil.copy(build/"StillBrief.exe",product)
        loaders = list((build/"build").glob("webview2-com-sys-*/out/x64/WebView2Loader.dll"))
        if len(loaders)!=1:
            raise ValueError("Expected exactly one WebView2 loader")
        shutil.copy(loaders[0],product)
        shutil.copy(ROOT.parent/"LICENSE",product)
        notices(target,product/"NOTICE.txt")
        output = OUT/f"StillBrief-{VERSION}-Windows-x64.zip"
        with zipfile.ZipFile(output,"w",zipfile.ZIP_DEFLATED) as dest:
            for f in product.iterdir():
                dest.write(f,f"StillBrief/{f.name}")
    else:
        arm = target.startswith("aarch64")
        label = "AppleSilicon" if arm else "Intel"
        output = OUT/f"StillBrief-{VERSION}-macOS-{label}.zip"
        bundle = temp/"StillBrief.app"
        c = bundle/"Contents"
        exe = c/"MacOS/StillBrief"
        res = c/"Resources"
        exe.parent.mkdir(parents=True)
        res.mkdir()
        shutil.copy(build/"StillBrief",exe)
        run("lipo",exe,"-verify_arch","arm64" if arm else "x86_64")
        shutil.copy(SRC/"icons/icon.icns",res)
        shutil.copy(ROOT.parent/"LICENSE",res)
        notices(target,res/"NOTICE.txt")
        info = dict(CFBundleName="StillBrief",CFBundleDisplayName="StillBrief",CFBundleExecutable="StillBrief",
            CFBundleIdentifier=CONFIG["identifier"], CFBundleShortVersionString=VERSION,CFBundleVersion=VERSION,
            CFBundlePackageType="APPL", CFBundleIconFile="icon.icns", NSHighResolutionCapable=True,
            CFBundleURLTypes=[dict(CFBundleURLName="StillBrief Pair",CFBundleURLSchemes=["stillbrief"])],
            LSMinimumSystemVersion=CONFIG["bundle"]["macOS"]["minimumSystemVersion"],
            LSApplicationCategoryType="public.app-category.productivity")
        sign_macos(bundle,info,"arm64" if arm else "x86_64")
        run("codesign","--verify","--deep","--strict",bundle)
        run("ditto","-c","-k","--keepParent",bundle,output)
    with zipfile.ZipFile(output) as z:
        if z.testzip():
            raise ValueError("Corrupt archive")
    print(output)

for triple in sys.argv[2:] or ("aarch64-apple-darwin","x86_64-apple-darwin","x86_64-pc-windows-gnu"):
    with TemporaryDirectory() as tmp:
        archive(Path(tmp),triple)
