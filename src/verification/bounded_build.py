"""Detached, bounded Gradle runner. Main build and tests have separate records."""
from datetime import datetime
from pathlib import Path
import json
import os
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
RUN = ROOT / 'Temp/api-integration-20261127'
PYTHON = sys.executable
MODES = {'main': ['compileJava', 'jar', 'reobfJar', 'assemble', '-x', 'test'], 'test': ['test']}


def save(path, value):
    temporary = path.with_suffix('.tmp')
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    temporary.replace(path)


def processes():
    command = "[Console]::OutputEncoding=[Text.Encoding]::UTF8; Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^(java|javac|python|powershell|cmd)\\.exe$' } | Select-Object ProcessId,ParentProcessId,CommandLine | ConvertTo-Json -Compress"
    result = subprocess.run(['powershell', '-NoProfile', '-Command', command],
                            capture_output=True, encoding='utf-8', timeout=15, check=True)
    data = json.loads(result.stdout) if result.stdout.strip() else []
    return data if isinstance(data, list) else [data]


def project_build(row):
    command = (row.get('CommandLine') or '').lower()
    return any(name in command for name in ['gradlewrappermain', 'gradleworkermain', 'gradletestexecutor', 'gradledaemon']) and (
        str(ROOT).lower() in command or 'gradle-4.10.3' in command)


def worker(mode, directory, seconds):
    args = ['-Dnet.minecraftforge.gradle.test_certs=false',
            '-PcnpcplusApiClasspath=../../CNPCplus-Fix/1.12.2Forge/build/classes/java/main',
            *MODES[mode], '--offline', '--console=plain', '--no-daemon']
    command = ['powershell', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
               str(Path.home() / '.config/opencode/scripts/run-jdk-utf8.ps1'),
               '-Command', subprocess.list2cmdline(['gradlew.bat', *args]), '-WorkDir', str(ROOT)]
    environment = dict(os.environ, JAVA_HOME='C:/BinApps/Java/JDK180')
    began = time.monotonic()
    record = {'mode': mode, 'started': datetime.now().isoformat(), 'worker_pid': os.getpid(),
              'timeout_seconds': seconds, 'command': command, 'timed_out': False,
              'test_executed': mode == 'test'}
    with (directory / 'stdout.log').open('wb') as out, (directory / 'stderr.log').open('wb') as err:
        child = subprocess.Popen(command, cwd=ROOT, env=environment, stdout=out, stderr=err)
        record['pid'] = child.pid
        save(directory / 'state.json', record)
        try:
            record['exit_code'] = child.wait(timeout=seconds)
            save(directory / 'state.json', record)
        except subprocess.TimeoutExpired:
            record['timed_out'] = True
            record['processes_at_timeout'] = processes()
            # child is the still-open process we created; /T only stops its descendants.
            stopped = subprocess.run(['taskkill', '/PID', str(child.pid), '/T', '/F'],
                                     capture_output=True, timeout=15)
            record['termination_exit_code'] = stopped.returncode
            try:
                record['exit_code'] = child.wait(timeout=10)
            except subprocess.TimeoutExpired:
                record['exit_code'] = None
    record['elapsed_seconds'] = round(time.monotonic() - began, 2)
    lines = (directory / 'stdout.log').read_text(encoding='utf-8', errors='replace').splitlines()
    record['gradle_tasks'] = [line for line in lines if line.startswith('> Task ')]
    record['last_stdout'] = lines[-25:]
    record['last_stderr'] = (directory / 'stderr.log').read_text(encoding='utf-8', errors='replace').splitlines()[-25:]
    record['java_after'] = [row for row in processes() if project_build(row)]
    save(directory / 'result.json', record)


if __name__ == '__main__':
    if sys.argv[1] == '_worker':
        worker(sys.argv[2], Path(sys.argv[3]), int(sys.argv[4]))
    elif sys.argv[1] == 'start':
        mode = sys.argv[2]
        assert mode in MODES
        # An unfinished record requires explicit diagnosis; never silently replace it.
        unfinished = [folder for folder in RUN.glob('gradle-*') if not (folder / 'result.json').exists()]
        assert not unfinished, f'Unfinished run exists; diagnose first: {unfinished}'
        existing = [row for row in processes() if project_build(row)]
        assert not existing, 'Gradle process exists; establish ownership before starting'
        directory = RUN / ('gradle-' + mode + '-' + datetime.now().strftime('%Y%m%d-%H%M%S'))
        directory.mkdir(parents=True)
        seconds = int(sys.argv[3]) if len(sys.argv) > 3 else 180
        with (directory / 'worker-stdout.log').open('wb') as out, (directory / 'worker-stderr.log').open('wb') as err:
            child = subprocess.Popen([PYTHON, '-I', '-B', str(Path(__file__).resolve()), '_worker', mode,
                                      str(directory), str(seconds)], cwd=ROOT, stdin=subprocess.DEVNULL,
                                     stdout=out, stderr=err,
                                     creationflags=subprocess.DETACHED_PROCESS | subprocess.CREATE_NEW_PROCESS_GROUP)
        save(directory / 'launch.json', {'worker_pid': child.pid, 'mode': mode, 'timeout_seconds': seconds})
        print(json.dumps({'worker_pid': child.pid, 'directory': str(directory)}, ensure_ascii=False))
    elif sys.argv[1] == 'status':
        directory = Path(sys.argv[2])
        path = directory / 'result.json'
        if path.exists():
            print(path.read_text(encoding='utf-8'))
        else:
            state = directory / 'state.json'
            print(state.read_text(encoding='utf-8') if state.exists() else (directory / 'launch.json').read_text(encoding='utf-8'))
            print(json.dumps(processes(), ensure_ascii=False))
            for name in ['stdout.log', 'stderr.log']:
                path = directory / name
                if path.exists():
                    print(name + '\n' + '\n'.join(path.read_text(encoding='utf-8', errors='replace').splitlines()[-20:]))
