"""Run the adapter contract on Java8 with existing read-only development classes."""
from pathlib import Path
from datetime import datetime
import json
import os
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
RUN = ROOT / 'Temp/api-integration-20261127' / ('host-contract-' + datetime.now().strftime('%Y%m%d-%H%M%S'))
RUN.mkdir(parents=True, exist_ok=True)
entries = [ROOT / 'build/libs/cnpcscripting-1.0.0-1.12.2Forge.jar']
entries += [Path(line[len('Classpath: '):]) for line in (ROOT / 'build/reobfJar/log.txt').read_text(encoding='utf-8').splitlines()
            if line.startswith('Classpath: ')]
classpath = os.pathsep.join(dict.fromkeys(map(str, [RUN, *entries])))
commands = [
    ['C:/BinApps/Java/JDK180/bin/javac.exe', '-encoding', 'UTF-8', '-cp', classpath, '-d', str(RUN),
     str(ROOT / 'src/verification/HostContractCheck.java'), str(ROOT / 'src/verification/ClientSmokeMod.java')],
    ['C:/BinApps/Java/JDK180/bin/java.exe', '-Dfile.encoding=UTF-8', '-cp', classpath,
      'verification.HostContractCheck', sys.executable],
    [sys.executable, '-I', '-B', str(ROOT / 'src/verification/python_worker_regression.py')],
    [sys.executable, '-I', '-B', str(ROOT / 'src/verification/python_check_regression.py')],
    [sys.executable, '-I', '-B', str(ROOT / 'src/verification/archive_audit.py')],
    [sys.executable, '-I', '-B', str(ROOT / 'src/verification/api_integration_audit.py')]]
results = []
for index, command in enumerate(commands):
    with (RUN / f'{index}-stdout.log').open('wb') as out, (RUN / f'{index}-stderr.log').open('wb') as err:
        process = subprocess.Popen(command, cwd=ROOT, stdout=out, stderr=err)
        record = {'step': index, 'command': command, 'pid': process.pid, 'timeout_seconds': 90, 'timed_out': False}
        results.append(record)
        (RUN / 'result.json').write_text(json.dumps(results, indent=2), encoding='utf-8')
        try:
            record['exit_code'] = process.wait(timeout=90)
        except subprocess.TimeoutExpired:
            record['timed_out'] = True
            subprocess.run(['taskkill', '/PID', str(process.pid), '/T', '/F'], capture_output=True, timeout=15)
            record['exit_code'] = process.wait(timeout=10)
    (RUN / 'result.json').write_text(json.dumps(results, indent=2), encoding='utf-8')
    print((RUN / f'{index}-stdout.log').read_text(encoding='utf-8', errors='replace'))
    if record['exit_code'] or record['timed_out']:
        print((RUN / f'{index}-stderr.log').read_text(encoding='utf-8', errors='replace'))
        break
(RUN / 'result.json').write_text(json.dumps(results, indent=2), encoding='utf-8')
assert len(results) == len(commands) and all(result['exit_code'] == 0 for result in results), results
