"""Check the actual release archive, not just compileJava output."""
from collections import Counter
from pathlib import Path
import hashlib
import json
import struct
import zipfile

ROOT = Path(__file__).resolve().parents[2]
JAR = ROOT / 'build/libs/cnpcscripting-1.0.0-1.12.2Forge.jar'
OUT = ROOT / 'Temp/api-integration-20261127/archive-audit.json'
issues = []
with zipfile.ZipFile(JAR) as archive:
    names = archive.namelist()
    if archive.testzip() is not None:
        issues.append('Release CRC check failed')
    classes = [name for name in names if name.endswith('.class')]
    duplicates = [name for name, count in Counter(classes).items() if count > 1]
    versions = Counter()
    for name in classes:
        data = archive.read(name)
        magic, minor, major = struct.unpack('>IHH', data[:8])
        if magic != 0xCAFEBABE or major > 52:
            issues.append(f'Unsupported class: {name} ({major})')
        versions[major] += 1
    if duplicates:
        issues.append('Duplicate classes inside release: ' + ', '.join(duplicates))
    forbidden = [name for name in names if name.startswith(('org/luaj/', 'verification/', 'com/yourname/', 'META-INF/versions/'))
                 or name == 'module-info.class' or 'zergatul' in name.lower()]
    if forbidden:
        issues.append('Unexpected packaged content: ' + ', '.join(forbidden))
    services = {}
    for name in names:
        if not name.startswith('META-INF/services/') or name.endswith('/'):
            continue
        providers = [line.split('#', 1)[0].strip() for line in archive.read(name).decode('utf-8').splitlines()]
        services[name] = list(dict.fromkeys(value for value in providers if value))
        for provider in services[name]:
            if provider.replace('.', '/') + '.class' not in names:
                issues.append('Missing service provider: ' + provider)
    for service in ['javax.script.ScriptEngineFactory', 'javax.tools.JavaCompiler']:
        if 'META-INF/services/' + service in names:
            issues.append('Unwanted global service: ' + service)
    truffle = services.get('META-INF/services/com.oracle.truffle.api.TruffleLanguage$Provider', [])
    if not any('JavaScriptLanguage' in name for name in truffle) or not any('RegexLanguage' in name for name in truffle):
        issues.append('Merged Truffle language providers are incomplete')
    for required in ['top/cnpcscripting/internal/luaj/vm2/Globals.class', 'python/cnpc_worker.py',
                     'python/cnpc_check.py', 'mixins.cnpcscripting.json', 'mcmod.info']:
        if required not in names:
            issues.append('Missing release resource: ' + required)
    class_set = set(classes)
    for name in ['cnpc_worker.py', 'cnpc_check.py']:
        if archive.read('python/' + name) != (ROOT / 'modules/python/src/main/resources/python' / name).read_bytes():
            issues.append('Packaged Python source differs: ' + name)

collisions = {}
runtime = [ROOT / 'libs/[自定义NPC] CustomNPCs_1.12.2-(05Jul20).jar', ROOT / 'libs/!mixinbooter-10.7.jar',
           ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/build/libs/cnpcplus-4.2.0-1.12.2Forge.jar']
for jar in runtime:
    with zipfile.ZipFile(jar) as archive:
        shared = sorted(class_set.intersection(archive.namelist()))
        collisions[jar.name] = shared
        if shared:
            issues.append('Release class collisions with ' + jar.name + ': ' + ', '.join(shared))
development = ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge/build/classes/java/main'
shared = sorted(class_set.intersection(str(path.relative_to(development)).replace('\\', '/')
                                      for path in development.rglob('*.class')))
collisions['cnpcplus-current-development-classes'] = shared
if shared:
    issues.append('Release collisions with current prerequisite classes: ' + ', '.join(shared))

result = {'jar': str(JAR.relative_to(ROOT)), 'sha256': hashlib.sha256(JAR.read_bytes()).hexdigest(),
          'bytes': JAR.stat().st_size, 'class_count': len(classes), 'class_major_versions': dict(versions),
          'duplicate_classes': duplicates, 'services': services, 'runtime_collisions': collisions,
          'issues': issues, 'passed': not issues}
OUT.parent.mkdir(parents=True, exist_ok=True)
OUT.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps(result, ensure_ascii=False, indent=2))
if issues:
    raise SystemExit(1)
