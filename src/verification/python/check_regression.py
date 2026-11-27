"""Run with CPython 3.15 -I -B. Checks never execute the inspected source."""
import runpy
from pathlib import Path

Analyzer = runpy.run_path('modules/python/src/main/resources/python/cnpc_check.py')['Analyzer']
checks = 0


def check(source, required=(), forbidden=()):
    global checks
    findings = Analyzer(source).analyze()
    codes = {f['code'] for f in findings}
    assert set(required) <= codes, (required, findings)
    assert not set(forbidden) & codes, (forbidden, findings)
    checks += 1
    return findings


findings = check('missing1()\nmissing2()\nmissing3()\n', ['undefined'])
assert len([f for f in findings if f['code'] == 'undefined']) == 3
findings = check('def broken(:\n    pass\nx = (\ny = !\n', ['syntax'])
assert len([f for f in findings if f['code'] == 'syntax']) == 3, findings
findings = check('return 1\nbreak\nnonlocal missing\ndef f(a, a):\n    pass\n', ['compile'])
assert len([f for f in findings if f['code'] == 'compile']) >= 4
check('def init(event):\n    if event:\n        value = 3\n    print(value)\n', ['uninitialized'])
check('def init(event):\n    if event:\n        value = 3\n    else:\n        value = 4\n    print(value)\n', forbidden=['undefined', 'uninitialized'])
check('def init(event):\n    while True:\n        pass\n', ['infinite-loop'])
check('def init(event):\n    while True:\n        if event:\n            break\n', forbidden=['infinite-loop'])
check('def f():\n    return 1\n    print(2)\n', ['unreachable'])
check('try:\n    print(1)\nexcept Exception:\n    pass\n', ['swallowed-exception'])
check('def f(a):\n    return a\nf()\n', ['arguments'])
check('def f(a):\n    return a\nf(1,2)\n', ['arguments'])
check('def f(a):\n    return a\nargs = []\nf(*args)\n', ['call-suspicious'], ['arguments'])
check('async def f():\n    pass\nf()\n', ['unawaited'])
check('async def f():\n    pass\nasync def g():\n    task = f()\n    await task\n', forbidden=['unawaited', 'undefined'])
check('def f(values=[]):\n    return values\n', ['mutable-default'])
check('def f(x):\n    return x is 42\n', ['identity-comparison'])
check('import json\nunused = 1\ndef never_called():\n    pass\n', ['unused-import', 'unused-variable', 'unused-function'])
check('dict = 3\n', ['shadow-builtin'])
check('import re\nre.match("x", "x")\n', ['deprecated'])
check('import missing_external_module_xyz\n', ['external-dependency'])
check('def f():\n' + '    print(1)\n' * 82, ['long-function'])
check('def a():\n    x = 3 * 4\n    y = x + 2\n    print(x, y)\ndef b():\n    p = 3 * 4\n    q = p + 2\n    print(p, q)\n', ['duplicate-code'])
check('def init(event):\n    log("ok")\n    dump(event)\n', forbidden=['undefined'])
check('def init(event):\n    value = [i*i for i in range(10)]\n    print(value)\n', forbidden=['undefined', 'uninitialized'])
check('def init(event):\n    fn = lambda x: x+1\n    print(fn(2))\n', forbidden=['undefined', 'uninitialized'])
check('def f(x, /, **kwargs):\n    return x\nf(1, x=2)\n', forbidden=['arguments'])
check('def init(event):\n    value = event.dynamic\n    for _ in range(3):\n        value = 1\n    value.custom()\n', forbidden=['api-missing'])
check('def init(event):\n    value = event.dynamic\n    try:\n        value = 1\n    except Exception:\n        value = event.dynamic\n    value.custom()\n', forbidden=['api-missing'])
check('def init(event):\n    value = event.dynamic\n    match event:\n        case 1:\n            value = 1\n    value.custom()\n', forbidden=['api-missing'])
check('def init(event):\n    match event:\n        case {"key": item, **rest}:\n            print(item, rest)\n', forbidden=['undefined', 'uninitialized'])
check('type Alias[T] = list[T]\ndef f[T](a: T) -> T:\n    print(T)\n    return a\n', forbidden=['undefined', 'uninitialized'])
check('def init(event):\n    if event and (value := 1):\n        pass\n    print(value)\n', ['uninitialized'])
check('class A:\n    def f(self):\n        return __class__\n', forbidden=['undefined', 'uninitialized'])
check('def init(event):\n    fn = lambda x=missing: x\n    print(fn())\n', ['undefined'])
check('import logging\nprint(logging.__version__)\n', ['deprecated'])
# Raising/opening/importing is inspected only; no marker file may be created.
marker = Path('Temp/port-1.21.1-20261126/check-must-not-execute.txt')
assert not marker.exists()
check(f'open({str(marker)!r}, "w").write("bad")\nraise RuntimeError("do not execute")\n')
assert not marker.exists()
for script in Path('examples').glob('*.py'):
    check(script.read_text(encoding='utf-8'), forbidden=['undefined', 'uninitialized', 'arguments'])
# Supplementary Unicode must map onto the Java editor's UTF-16 offsets.
text = 'print("中😀"); missing()\n'
finding = next(f for f in check(text, ['undefined']) if f['code'] == 'undefined')
assert finding['offset'] == len(text[:text.index('missing')].encode('utf-16-le')) // 2
report = f'PASS: {checks} static-analysis cases; all requested diagnostic categories, multiple findings, no script execution, Unicode offsets, injected globals and three delivered examples\n'
Path('Temp/port-1.21.1-20261126/python-check-regression.txt').write_text(report, encoding='utf-8')
print(report)
