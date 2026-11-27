"""Verify the read-only prerequisite and the addon's public host boundary."""
from pathlib import Path
import hashlib
import json
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
UPSTREAM = ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge'
RUN = ROOT / 'Temp/api-integration-20261127'
BASELINE = RUN / 'upstream-baseline.json'


def snapshot():
    files = [file for directory in ['src', 'api', 'gradle']
             for file in (UPSTREAM / directory).rglob('*') if file.is_file()]
    files += [file for file in UPSTREAM.iterdir() if file.is_file()]
    files += list((UPSTREAM / 'build/libs').glob('*.jar'))
    return {str(file.relative_to(UPSTREAM)): hashlib.sha256(file.read_bytes()).hexdigest()
            for file in sorted(files)}


if __name__ == '__main__':
    RUN.mkdir(parents=True, exist_ok=True)
    if sys.argv[1:] == ['baseline']:
        assert not BASELINE.exists(), 'Do not replace an existing prerequisite baseline'
        data = snapshot()
        BASELINE.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding='utf-8')
        source = list((ROOT / 'src/main/java').rglob('*.java'))
        for file in source:
            file.read_text(encoding='utf-8')
        print(f'Baseline saved: {len(data)} prerequisite files; {len(source)} UTF-8 Java files')
    else:
        old = json.loads(BASELINE.read_text(encoding='utf-8'))
        new = snapshot()
        changed = [key for key in old.keys() | new.keys() if old.get(key) != new.get(key)]
        assert not changed, f'Prerequisite changed: {changed}'
        forbidden = ['bin.cnpcplus.script.', 'ScriptContainer.Current', 'ScriptContainerAccess',
                     'controller.factories', 'controller.languages']
        violations = [(str(file.relative_to(ROOT)), token)
                      for file in (ROOT / 'src/main/java/top/cnpcscripting').rglob('*.java')
                      for token in forbidden if token in file.read_text(encoding='utf-8')
                      and not (token == 'bin.cnpcplus.script.' and
                               token not in file.read_text(encoding='utf-8').replace('"bin.cnpcplus.script.tools."', ''))]
        assert not violations, violations
        config = json.loads((ROOT / 'src/main/resources/mixins.cnpcscripting.json').read_text(encoding='utf-8'))
        assert config['mixins'] == ['LegacyLanguageNbtMixin'] and not config.get('client'), config
        with zipfile.ZipFile(ROOT / 'build/libs/cnpcscripting-1.0.0-1.12.2Forge.jar') as archive:
            names = archive.namelist()
            mixins = [name for name in names if name.startswith('top/cnpcscripting/mixin/') and name.endswith('.class')]
            assert mixins == ['top/cnpcscripting/mixin/LegacyLanguageNbtMixin.class'], mixins
            assert 'top/cnpcscripting/engine/AddonScriptEngine.class' not in names
            assert 'top/cnpcscripting/client/LanguagePanel.class' not in names
        required = ['ScriptHostApi', 'ScriptRuntime', 'ScriptPage', 'ScriptScope',
                    'ScriptMetadataApi', 'ScriptDiagnosticApi', 'EditorContext']
        classes = UPSTREAM / 'build/classes/java/main/bin/cnpcplus/api/script'
        assert all((classes / (name + '.class')).is_file() for name in required)
        jar = UPSTREAM / 'build/libs/cnpcplus-4.2.0-1.12.2Forge.jar'
        with zipfile.ZipFile(jar) as archive:
            missing = [name for name in required if f'bin/cnpcplus/api/script/{name}.class' not in archive.namelist()]
        result = {'read_only_files': len(new), 'read_only_unchanged': True, 'public_boundary': 'PASS',
                  'development_classes': str(classes), 'production_missing_classes': missing,
                  'production_validation': 'BLOCKED' if missing else 'NOT_RUN'}
        (RUN / 'integration-audit.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
        print(json.dumps(result, ensure_ascii=False, indent=2))
