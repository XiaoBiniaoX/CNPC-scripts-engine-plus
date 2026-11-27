"""Run the production Forge/Java8 jars in an isolated, loopback-only test world."""
from pathlib import Path
import json
import gzip
import os
import shutil
import subprocess
import struct
import threading
import time
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
RUN = ROOT / 'Temp/api-integration-20261127/server-smoke'
with zipfile.ZipFile(ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/build/libs/cnpcplus-4.2.0-1.12.2Forge.jar') as prerequisite:
    assert 'bin/cnpcplus/api/script/ScriptHostApi.class' in prerequisite.namelist(), 'BLOCKED: build the new CNPCplus production JAR first'
WORLD = 'smoke-world-' + time.strftime('%H%M%S')
RUN.mkdir(parents=True, exist_ok=True)
(RUN / 'mods').mkdir(exist_ok=True)
for source in [ROOT / 'build/libs/cnpcscripting-1.0.0-1.12.2Forge.jar',
               ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/build/libs/cnpcplus-4.2.0-1.12.2Forge.jar',
               ROOT / 'libs/!mixinbooter-10.7.jar', ROOT / 'libs/[自定义NPC] CustomNPCs_1.12.2-(05Jul20).jar']:
    shutil.copy2(source, RUN / 'mods' / source.name)
shutil.copy2(ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/eula.txt', RUN / 'eula.txt')
shutil.copy2(ROOT / 'src/verification/server-smoke.js', RUN / 'verification.js')
languages = {'Python': 'Python 3.15', 'Java': 'Java', 'JavaScript': 'ECMAScript',
             'Groovy': 'Groovy 4.x', 'Lua': 'Lua 5.2 (LuaJ)', 'ES2021': 'ES2021 (GraalJS)'}
samples = []
for group in ['正常脚本', '损坏脚本']:
    for file in sorted((ROOT / '测试脚本' / group).glob('*/*')):
        if file.suffix == '.mjs':
            shutil.copy2(file, RUN / file.name)
            continue
        samples.append({'name': str(file.relative_to(ROOT / '测试脚本')), 'language': languages[file.parent.name],
                        'code': file.read_text(encoding='utf-8'), 'valid': group == '正常脚本'})
for file in sorted((ROOT / 'examples').glob('*')):
    language = {'.py': 'Python 3.15', '.java': 'Java', '.groovy': 'Groovy 4.x'}[file.suffix]
    samples.append({'name': 'examples/' + file.name, 'language': language,
                    'code': file.read_text(encoding='utf-8'), 'valid': True, 'example': True})
(RUN / 'samples.json').write_text(json.dumps(samples, ensure_ascii=True), encoding='utf-8')
for name, code in [('await', 'await Promise.resolve(1);'), ('for-await', 'for await (const item of []) {}')]:
    (RUN / ('invalid-' + name + '.mjs')).write_text(code, encoding='utf-8')
(RUN / 'server.properties').write_text('\n'.join([
    'server-ip=127.0.0.1', 'server-port=0', 'online-mode=false', 'enable-query=false',
    'enable-rcon=false', 'view-distance=2', 'max-players=1', 'level-type=FLAT',
    'level-seed=1', 'generate-structures=false', 'level-name=' + WORLD, 'max-tick-time=120000']) + '\n', encoding='utf-8')
forge = CACHE / 'forge_gradle/maven_downloader/net/minecraftforge/forge/1.12.2-14.23.5.2860/forge-1.12.2-14.23.5.2860-universal.jar'
classpath = [forge]
with zipfile.ZipFile(forge) as jar:
    manifest = jar.read('META-INF/MANIFEST.MF').decode().replace('\r\n ', '').replace('\n ', '')
    entries = next(line for line in manifest.splitlines() if line.startswith('Class-Path: '))[12:].split()
for entry in entries:
    if not entry.startswith('libraries/'):
        continue
    relative = entry[len('libraries/'):]
    library = CACHE / 'forge_gradle/maven_downloader' / relative
    if not library.is_file():
        parts = relative.split('/')
        folder = CACHE / 'modules-2/files-2.1' / '.'.join(parts[:-3]) / parts[-3] / parts[-2]
        library = next(folder.rglob(parts[-1]))
    classpath.append(library)
classpath.append(CACHE / 'forge_gradle/minecraft_user_repo/mcp/1.12.2-20200226.224830/joined/downloadServer/server.jar')
java = Path('C:/BinApps/Java/JDK180/bin/java.exe')
process = subprocess.Popen([str(java), '-Xmx2G', '-Dfile.encoding=UTF-8', '-cp', os.pathsep.join(map(str, classpath)),
                            'net.minecraftforge.fml.relauncher.ServerLaunchWrapper', 'nogui'], cwd=RUN,
                           stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           text=True, encoding='utf-8', errors='replace', env={**os.environ, 'TEMP': str(RUN), 'TMP': str(RUN)})
watchdog = threading.Timer(240, process.kill)
watchdog.start()
ready = passed = summoned = False
try:
    with (RUN / 'smoke-output.log').open('w', encoding='utf-8') as log:
        for line in process.stdout:
            log.write(line)
            log.flush()
            if any(word in line for word in ['ERROR', 'Exception', 'SMOKE_', 'Done (', 'Stopping server']):
                print(line.rstrip(), flush=True)
            if 'Done (' in line and not ready:
                ready = True
                process.stdin.write('save-all\n')
                process.stdin.flush()
            if 'Saved the world' in line and not summoned:
                summoned = True
                script = 'load("verification.js")'
                world = gzip.decompress((RUN / WORLD / 'level.dat').read_bytes())
                spawn = []
                for axis in [b'SpawnX', b'SpawnY', b'SpawnZ']:
                    key = b'\x03\x00\x06' + axis
                    offset = world.index(key) + len(key)
                    spawn.append(struct.unpack('>i', world[offset:offset + 4])[0])
                command = 'summon customnpcs:customnpc ' + ' '.join(map(str, spawn)) + ' {ScriptEnabled:1b,ScriptLanguage:"ECMAScript",Scripts:[{Script:' + json.dumps(script) + '}]}\n'
                process.stdin.write(command)
                process.stdin.flush()
            if 'ENGINEPLUS_SMOKE_PASS' in line or 'ENGINEPLUS_SMOKE_FAIL' in line:
                passed = 'ENGINEPLUS_SMOKE_PASS' in line
                process.stdin.write('save-all\nstop\n')
                process.stdin.flush()
finally:
    watchdog.cancel()
    if process.poll() is None:
        process.kill()
exit_code = process.wait(timeout=10)
print(f'ready={ready} passed={passed} exit={exit_code} log={RUN / "smoke-output.log"}')
if not ready or not passed or exit_code:
    raise SystemExit(1)
