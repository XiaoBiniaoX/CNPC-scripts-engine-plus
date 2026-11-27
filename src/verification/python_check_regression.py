"""Focused non-executing analyzer regression, runnable with CPython 3.15."""
from pathlib import Path
import importlib.util

ROOT = Path(__file__).resolve().parents[2]
path = ROOT / 'modules/python/src/main/resources/python/cnpc_check.py'
spec = importlib.util.spec_from_file_location('cnpc_check', path)
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)

example = (ROOT / 'examples/npc_async.py').read_text(encoding='utf-8')
findings = checker.Analyzer(example, globals={'event'}).analyze()
assert not [item for item in findings if item['severity'] == 'ERROR'], findings

source = '''
raise RuntimeError("analysis must not execute")
pending = None
def submit():
    global pending
    pending = object()
def tick():
    global pending
    if pending is not None and pending.done():
        pending.result()
        pending = None
'''
assert not [item for item in checker.Analyzer(source).analyze() if item['code'] == 'api-missing']

# Definitely None values still produce errors when no event can rebind them.
for source in ['value = None\nvalue.done()\n', 'value = None\ndef tick():\n    value.done()\n',
               'def tick():\n    value = None\n    value.done()\n']:
    assert any(item['code'] == 'api-missing' for item in checker.Analyzer(source).analyze()), source
assert any(item['code'] == 'undefined' for item in checker.Analyzer('def tick():\n    missing_name()\n').analyze())
print('ENGINEPLUS_PYTHON_CHECK_PASS')
