"""Run only with a disposable emulator and an installed .plannerqa instrumentation build."""
from pathlib import Path
from tempfile import TemporaryDirectory
import json
import os
import socket
import subprocess as sp
import sys
import time

root = Path(__file__).resolve().parents[2]
rust = root/'desktop/src-tauri'
qa = 'com.focusinbox.app.plannerqa'
serial = os.environ['ANDROID_SERIAL']
if not serial.startswith('emulator-'):
    sys.exit('Choose a test emulator using ANDROID_SERIAL')
adb = ['adb', '-s', serial]
# Build before the two devices start waiting for each other. Running the
# executable directly keeps a parallel release build out of the handshake.
build = sp.check_output(['cargo', 'test', '--locked', '--offline', '--release',
                         '--no-run', '--message-format=json'], cwd=rust, text=True)
binary, = (row['executable'] for row in map(json.loads, build.splitlines())
           if row.get('executable') and row['profile']['test'] and row['target']['name']=='StillBrief')
test = [binary, '--ignored', '--exact', 'tests::android_handoff']
with TemporaryDirectory() as temp:
    profile = Path(temp)/'StillBrief-pair.json'
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0))
        port = str(sock.getsockname()[1])
    with sp.Popen([sys.executable,'-B',root/'sync-server/serve.py','--ip','127.0.0.1',
                   '--port',port,'--data',temp],stdout=sp.DEVNULL) as server:
        try:
            for _ in range(150):
                if profile.is_file():
                    break
                time.sleep(.05)
            sp.run(adb+['reverse','tcp:'+port,'tcp:'+port],check=True)
            sp.run(adb+['shell','run-as',qa,'mkdir','-p','files'],check=True)
            for name, filename in [('LinkedDesktopTest','desktop-test.json'),
                                   ('HandoffNetworkTest','handoff-test.json')]:
                sp.run(adb+['shell','run-as',qa,'tee','files/'+filename],
                       input=profile.read_bytes(),stdout=sp.DEVNULL,check=True)
                env = dict(os.environ,SB_HANDOFF_PROFILE=str(profile))
                if name == 'LinkedDesktopTest':
                    env['SB_DESKTOP_FIRST']='1'
                else:
                    env.pop('SB_DESKTOP_FIRST',None)
                with sp.Popen(test,cwd=rust,env=env) as client:
                    try:
                        result=sp.run(adb+['shell','am','instrument','-w','-r','-e','class',
                            'com.focusinbox.app.'+name,'-e','handoff','1',
                            qa+'.test/androidx.test.runner.AndroidJUnitRunner'],
                            stdout=sp.PIPE,timeout=105,check=True,text=True)
                        print(result.stdout)
                        if 'OK (1 test)' not in result.stdout or 'INSTRUMENTATION_STATUS_CODE: 0' not in result.stdout:
                            sys.exit('Phone handoff failed')
                        if client.wait(timeout=15)!=0:
                            sys.exit('Desktop handoff failed')
                    finally:
                        if client.poll() is None:
                            client.terminate()
        finally:
            server.terminate()
            sp.run(adb+['reverse','--remove','tcp:'+port],check=False)
            sp.run(adb+['shell','run-as',qa,'rm','-f','files/handoff-test.json','files/desktop-test.json'],check=False)

