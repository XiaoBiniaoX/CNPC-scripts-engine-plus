"""Check the delivered documents, examples and API provenance without running Minecraft."""
from datetime import datetime
from pathlib import Path
import ast
import hashlib
import json
import re

ROOT = Path(__file__).resolve().parents[2]
UPSTREAM = ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge'
RUN = ROOT / 'Temp/api-integration-20261127'
issues = []
normal = sorted((ROOT / '测试脚本/正常脚本').glob('*/*'))
broken = sorted((ROOT / '测试脚本/损坏脚本').glob('*/*'))
examples = sorted((ROOT / 'examples').glob('*'))
main = [path for path in normal if path.suffix != '.mjs']
if (len(main), len(normal) - len(main), len(broken), len(examples)) != (35, 1, 18, 7):
    issues.append('Unexpected script counts')
console = re.compile(r'(?<![\w.])(?:print|println)\s*\(|System\.out\.(?:print|println)\s*\(')
for path in main + broken + examples:
    text = path.read_text(encoding='utf-8')
    if console.search(text):
        issues.append('Console-based sample output: ' + str(path.relative_to(ROOT)))
    if path not in broken and not re.search(r'[.:]say\s*\(', text):
        issues.append('Missing NPC say: ' + str(path.relative_to(ROOT)))
    if path.suffix == '.py' and path not in broken:
        ast.parse(text, filename=str(path))

languages = ['JavaScript-ES5', 'Python315', 'Java8', 'Groovy4', 'Lua52', 'ES2021']
for language in languages:
    path = ROOT / '脚本规范' / (language + '脚本规范.txt')
    text = path.read_text(encoding='utf-8')
    for required in ['2026-11-27', 'CNPC-CNPCplus语言无关API规范.txt', 'event', '回调']:
        if required not in text:
            issues.append(f'Missing {required} in {path.name}')
    if len(text.splitlines()) < 100:
        issues.append('Incomplete language guide: ' + path.name)

docs = [ROOT / name for name in ['README.md', '使用说明.md', '补全说明.md', '功能对照.md', '验证报告.md',
                                '脚本规范/README.md', '测试脚本/README.md', 'modules/README.md', 'modules/es2021/README.md']]
for path in docs:
    text = path.read_text(encoding='utf-8')
    for target in re.findall(r'\[[^\]]*\]\(([^)]+)\)', text):
        if '://' in target or target.startswith('#'):
            continue
        if not (path.parent / target.split('#', 1)[0]).exists():
            issues.append(f'Broken link in {path.name}: {target}')

manifest = json.loads((RUN / 'api-export-manifest.json').read_text(encoding='utf-8'))
for relative, expected in manifest['files'].items():
    if hashlib.sha256((UPSTREAM / relative).read_bytes()).hexdigest() != expected:
        issues.append('API snapshot drift: ' + relative)
digest = hashlib.sha256(json.dumps(manifest['files'], sort_keys=True).encode()).hexdigest()
if digest != manifest['sha256'] or digest not in (ROOT / '脚本规范/CNPCplus API.txt').read_text(encoding='utf-8'):
    issues.append('CNPCplus API provenance mismatch')
cnpc = ROOT / 'libs/[自定义NPC] CustomNPCs_1.12.2-(05Jul20).jar'
if hashlib.sha256(cnpc.read_bytes()).hexdigest() not in (ROOT / '脚本规范/CNPC API.txt').read_text(encoding='utf-8'):
    issues.append('CNPC API provenance mismatch')
common = (ROOT / '脚本规范/CNPC-CNPCplus语言无关API规范.txt').read_text(encoding='utf-8')
for required in ['cnpcscripting:es2021.js', 'TIMED_OUT', 'UNKNOWN', 'UTF-16', 'ScriptHostApi', 'NPC.say']:
    if required not in common:
        issues.append('Missing common API contract: ' + required)

result = {'checked_at': datetime.now().isoformat(), 'normal_main': len(main), 'module_helpers': len(normal) - len(main),
          'broken': len(broken), 'examples': len(examples), 'language_guides': len(languages),
          'markdown_documents': len(docs), 'cnpcplus_api_sha256': digest, 'issues': issues, 'passed': not issues}
(RUN / 'delivery-audit.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps(result, ensure_ascii=False, indent=2))
if issues:
    raise SystemExit(1)
