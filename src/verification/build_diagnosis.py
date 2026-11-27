"""Read-only process/archive diagnosis. Does not launch Gradle or stop any process."""
from datetime import datetime
from pathlib import Path
import hashlib
import json
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
RUN = ROOT / 'Temp/api-integration-20261127'


def java_processes():
    command = "Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^(java|javac)\\.exe$' } | ForEach-Object { $build=$_.CommandLine -match 'GradleDaemon|GradleWrapperMain|GradleWorkerMain|GradleTestExecutor|specialsource|javac'; [pscustomobject]@{pid=$_.ProcessId; parent_pid=$_.ParentProcessId; name=$_.Name; build_candidate=$build; command=$(if($build){$_.CommandLine}else{'unrelated; omitted'})} } | ConvertTo-Json -Compress"
    result = subprocess.run(['powershell', '-NoProfile', '-Command', command],
                            capture_output=True, text=True, encoding='utf-8', timeout=15, check=True)
    data = json.loads(result.stdout) if result.stdout.strip() else []
    return data if isinstance(data, list) else [data]


def artifact(path):
    result = {'path': str(path.relative_to(ROOT)), 'exists': path.is_file()}
    if not path.is_file():
        return result
    result.update(bytes=path.stat().st_size, modified=datetime.fromtimestamp(path.stat().st_mtime).isoformat(),
                  sha256=hashlib.sha256(path.read_bytes()).hexdigest())
    if not zipfile.is_zipfile(path):
        result['archive_error'] = 'Not a complete ZIP/JAR'
        return result
    with zipfile.ZipFile(path) as archive:
        result['crc_error'] = archive.testzip()
        names = archive.namelist()
        result['entries'] = len(names)
        result['mixins'] = json.loads(archive.read('mixins.cnpcscripting.json'))
        result['public_runtime_adapter'] = 'top/cnpcscripting/engine/RuntimeSource.class' in names
        result['worker_matches_source'] = archive.read('python/cnpc_worker.py') == (
            ROOT / 'modules/python/src/main/resources/python/cnpc_worker.py').read_bytes()
    inputs = [file for folder in ['src/main', 'modules/python/src/main/resources']
              for file in (ROOT / folder).rglob('*') if file.is_file()]
    inputs += [ROOT / 'build.gradle', ROOT / 'gradle.properties']
    result['newer_inputs'] = [str(file.relative_to(ROOT)) for file in inputs
                              if file.stat().st_mtime > path.stat().st_mtime]
    return result


if __name__ == '__main__':
    archives = [artifact(ROOT / name) for name in [
        'build/libs/cnpcscripting-1.0.0-1.12.2Forge.jar', 'build/reobfJar/output.jar']]
    result = {'checked_at': datetime.now().isoformat(), 'java_processes': java_processes(),
              'archives': archives, 'prior_shell_exit_code': None, 'user_reported_build_exit_code': 1,
              'prior_shell_note': 'User reported BUILD_EXIT_CODE=1 at test. Original process handle unavailable; Shell.NotFoundError does not independently confirm the Gradle exit code.',
              'archives_identical': archives[0].get('sha256') == archives[1].get('sha256')}
    RUN.mkdir(parents=True, exist_ok=True)
    target = RUN / 'build-diagnosis.json'
    target.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(result, ensure_ascii=False, indent=2))
