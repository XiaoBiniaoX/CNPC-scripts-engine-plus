"""Export current prerequisite API without building or modifying the prerequisite."""
from datetime import date
from pathlib import Path
import hashlib
import json
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
UPSTREAM = ROOT.parent.parent / 'CNPCplus-Fix/1.12.2Forge'
CLASSES = UPSTREAM / 'build/classes/java/main'
SOURCE = UPSTREAM / 'src/main/java'
OUT = ROOT / '脚本规范/CNPCplus API.txt'
JAVAP = 'C:/BinApps/Java/JDK180/bin/javap.exe'

intro = OUT.read_text(encoding='utf-8').split('适用：', 1)[1].split('公开签名目录', 1)[0]
files = sorted(file for folder in ['bin/cnpcplus/api/script', 'bin/cnpcplus/script/tools']
               for file in (CLASSES / folder).glob('*.class') if not re.search(r'\$\d', file.stem))
names = [str(file.relative_to(CLASSES).with_suffix('')).replace('\\', '.').replace('/', '.') for file in files]
outputs = []
for index in range(0, len(names), 35):
    result = subprocess.run([JAVAP, '-J-Dfile.encoding=UTF-8', '-public', '-constants', '-classpath', str(CLASSES),
                             *names[index:index + 35]], capture_output=True, encoding='utf-8', check=True, timeout=30)
    outputs.append(result.stdout)
source_files = sorted(file for folder in ['bin/cnpcplus/api/script', 'bin/cnpcplus/script/tools']
                      for file in (SOURCE / folder).glob('*.java'))
manifest = {str(file.relative_to(UPSTREAM)): hashlib.sha256(file.read_bytes()).hexdigest()
            for file in source_files + files}
digest = hashlib.sha256(json.dumps(manifest, sort_keys=True).encode()).hexdigest()
text = ('CNPCplus API — Forge 1.12.2 当前开发契约\n' + '=' * 72 + '\n'
        + '生成日期：' + str(date.today()) + '\n'
        + '来源：前置当前源码 + 已有 build/classes/java/main（只读；未编译或重打包前置）。\n'
        + '快照 SHA256：' + digest + '\n'
        + '重要：不是旧生产 JAR 的接口清单，也不证明生产回归通过；用户后续编译新版前置。\n'
        + '语言无关调用规则见 CNPC-CNPCplus语言无关API规范.txt；本文件是完整公开签名/源码语义附录。\n'
        + '适用：' + intro
        + '\n公开签名目录（javap -public -constants；含非公开辅助类名，仅公开类型供脚本引用）\n'
        + ''.join(outputs)
        + '\n源码语义与参数名参考（只读快照；宿主扩展 API 与脚本工具分开阅读）\n')
for file in source_files:
    text += '\n===== ' + str(file.relative_to(SOURCE)) + ' =====\n' + file.read_text(encoding='utf-8')
OUT.write_text(text, encoding='utf-8')
target = ROOT / 'Temp/api-integration-20261127/api-export-manifest.json'
target.write_text(json.dumps({'sha256': digest, 'types': len(names), 'files': manifest}, ensure_ascii=False, indent=2), encoding='utf-8')
print(f'CURRENT_API_EXPORT_PASS types={len(names)} source_files={len(source_files)} lines={len(text.splitlines())} sha256={digest}')
