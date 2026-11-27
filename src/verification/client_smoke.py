"""Launch the production client jars with a temporary GUI verification mod."""
from pathlib import Path
import json
import os
import shutil
import subprocess
import threading
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
with zipfile.ZipFile(ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/build/libs/cnpcplus-4.2.0-1.12.2Forge.jar') as prerequisite:
    assert 'bin/cnpcplus/api/script/ScriptHostApi.class' in prerequisite.namelist(), 'BLOCKED: new CNPCplus production JAR required'
RUN = ROOT / 'Temp/api-integration-20261127/client-smoke'
RUN.mkdir(parents=True, exist_ok=True)
for folder in ['mods', 'natives', 'classes', 'downloads']:
    (RUN / folder).mkdir(exist_ok=True)
for source in [ROOT / 'build/libs/cnpcscripting-1.0.0-1.12.2Forge.jar',
               ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/build/libs/cnpcplus-4.2.0-1.12.2Forge.jar',
               ROOT / 'libs/!mixinbooter-10.7.jar', ROOT / 'libs/[自定义NPC] CustomNPCs_1.12.2-(05Jul20).jar']:
    shutil.copy2(source, RUN / 'mods' / source.name)
forge = CACHE / 'forge_gradle/maven_downloader/net/minecraftforge/forge/1.12.2-14.23.5.2860/forge-1.12.2-14.23.5.2860-universal.jar'
base = CACHE / 'forge_gradle/minecraft_user_repo/mcp/1.12.2-20200226.224830/joined'
version = json.loads((base / 'downloadJson/version.json').read_text(encoding='utf-8'))
classpath = [forge]

def library(path, url=None):
    relative = Path(path)
    cached = CACHE / 'forge_gradle/maven_downloader' / relative
    if zipfile.is_zipfile(cached):
        return cached
    parts = path.split('/')
    folder = CACHE / 'modules-2/files-2.1' / '.'.join(parts[:-3]) / parts[-3] / parts[-2]
    existing = [file for file in folder.glob('*/' + parts[-1]) if zipfile.is_zipfile(file)]
    if existing:
        return existing[0]
    target = RUN / 'downloads' / relative.name
    if not zipfile.is_zipfile(target):
        urllib.request.urlretrieve(url, target)
        if not zipfile.is_zipfile(target):
            raise ValueError('Downloaded library is not a valid JAR: ' + str(target))
    return target

with zipfile.ZipFile(forge) as jar:
    manifest = jar.read('META-INF/MANIFEST.MF').decode().replace('\r\n ', '').replace('\n ', '')
    entries = next(line for line in manifest.splitlines() if line.startswith('Class-Path: '))[12:].split()
for entry in entries:
    if entry.startswith('libraries/'):
        path = entry[len('libraries/'):]
        classpath.append(library(path, 'https://libraries.minecraft.net/' + path))
for item in version['libraries']:
    allowed = 'rules' not in item
    for rule in item.get('rules', []):
        if 'os' not in rule or rule['os']['name'] == 'windows':
            allowed = rule['action'] == 'allow'
    if not allowed:
        continue
    downloads = item['downloads']
    if 'artifact' in downloads:
        artifact = downloads['artifact']
        classpath.append(library(artifact['path'], artifact['url']))
    if 'natives' in item:
        key = item['natives']['windows'].replace('${arch}', '64')
        artifact = downloads['classifiers'][key]
        with zipfile.ZipFile(library(artifact['path'], artifact['url'])) as archive:
            for name in archive.namelist():
                if name.lower().endswith('.dll'):
                    (RUN / 'natives' / Path(name).name).write_bytes(archive.read(name))
classpath.append(base / 'downloadClient/client.jar')
classpath = list(dict.fromkeys(classpath))
jdk = Path('C:/BinApps/Java/JDK180')
subprocess.run([str(jdk / 'bin/javac.exe'), '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, classpath)),
                '-d', str(RUN / 'classes'), str(ROOT / 'src/verification/ClientSmokeMod.java')], check=True)
with zipfile.ZipFile(RUN / 'mods/client-smoke.jar', 'w') as archive:
    for file in (RUN / 'classes').rglob('*.class'):
        archive.write(file, str(file.relative_to(RUN / 'classes')).replace('\\', '/'))
(RUN / 'options.txt').write_text('lang:zh_cn\nguiScale:2\nfullscreen:false\nfboEnable:true\n', encoding='utf-8')
command = [str(jdk / 'bin/java.exe'), '-Xmx2G', '-Dfile.encoding=UTF-8', '-Djava.library.path=' + str(RUN / 'natives'),
           '-cp', os.pathsep.join(map(str, classpath)), 'net.minecraft.launchwrapper.Launch',
           '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--gameDir', str(RUN),
           '--assetsDir', str(CACHE / 'forge_gradle/assets'), '--assetIndex', '1.12', '--version', '1.12.2',
           '--username', 'PortSmoke', '--uuid', '00000000000000000000000000000001', '--accessToken', '0',
           '--userProperties', '{}', '--width', '1100', '--height', '700']
process = subprocess.Popen(command, cwd=RUN, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           text=True, encoding='utf-8', errors='replace', env={**os.environ, 'TEMP': str(RUN), 'TMP': str(RUN)})
watchdog = threading.Timer(180, process.kill)
watchdog.start()
passed = False
try:
    with (RUN / 'client-output.log').open('w', encoding='utf-8') as log:
        for line in process.stdout:
            log.write(line)
            log.flush()
            if any(word in line for word in ['ERROR', 'Exception', 'ENGINEPLUS_CLIENT', 'OpenGL', 'LWJGL']):
                print(line.rstrip(), flush=True)
            if 'ENGINEPLUS_CLIENT_PASS' in line:
                passed = True
finally:
    watchdog.cancel()
    if process.poll() is None:
        process.kill()
exit_code = process.wait()
print(f'passed={passed} exit={exit_code} log={RUN / "client-output.log"}')
if not passed or exit_code:
    raise SystemExit(1)
