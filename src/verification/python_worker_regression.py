"""Exercise the real worker protocol, nested invocations and callback event lifetime."""
from pathlib import Path
import json
import queue
import subprocess
import sys
import threading

ROOT = Path(__file__).resolve().parents[2]
worker = ROOT / 'modules/python/src/main/resources/python/cnpc_worker.py'
process = subprocess.Popen([sys.executable, '-I', '-B', str(worker)], stdin=subprocess.PIPE,
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding='utf-8')
messages = queue.Queue()


def reader():
    for line in process.stdout:
        messages.put(json.loads(line))


threading.Thread(target=reader, daemon=True).start()


def receive(kind):
    message = messages.get(timeout=10)
    assert message.get('kind') == kind, message
    assert 'error' not in message, message
    return message


def send(message):
    process.stdin.write(json.dumps(message) + '\n')
    process.stdin.flush()


try:
    assert receive('ready')['version'].startswith('3.15.')
    code = '''
assert 'event' not in globals()
def outer(argument):
    assert event['tag'] == 'outer'
    argument['remote'].ping()
    assert event['tag'] == 'outer', 'nested call lost outer event'
def inner(argument):
    assert event['tag'] == argument['tag'] == 'inner'
def later():
    assert 'event' not in globals(), 'callback inherited stale event'
    print('callback output')
def setup(argument):
    argument['remote'].register(later)
def verify(argument):
    assert 'event' not in globals()
'''
    send({'kind': 'load', 'code': code, 'globals': {}})
    receive('result')
    outer = {'tag': 'outer', 'remote': {'$java': 1}}
    send({'kind': 'run', 'function': 'outer', 'globals': {'event': outer}, 'event': outer})
    request = receive('rpc')
    assert request['op'] == 'get' and request['name'] == 'ping', request
    send({'value': {'$method': 'ping', '$target': 1}})
    request = receive('rpc')
    assert request['op'] == 'call'
    inner = {'tag': 'inner'}
    send({'kind': 'run', 'function': 'inner', 'globals': {'event': inner}, 'event': inner})
    receive('result')
    send({'value': None})
    receive('result')
    send({'kind': 'run', 'function': 'setup', 'globals': {}, 'event': outer})
    assert receive('rpc')['name'] == 'register'
    send({'value': {'$method': 'register', '$target': 1}})
    callback = receive('rpc')['args'][0]['$callback']
    send({'value': None})
    receive('result')
    send({'kind': 'callback', 'id': callback, 'method': 'run', 'args': [], 'globals': {}})
    assert 'callback output' in receive('callback_result')['output']
    send({'kind': 'run', 'function': 'verify', 'globals': {}, 'event': None})
    receive('result')
    send({'kind': 'run', 'function': 'absent', 'globals': {}, 'event': None})
    assert receive('result')['missing'] is True
    print('ENGINEPLUS_WORKER_PROTOCOL_PASS')
finally:
    process.stdin.close()
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait(timeout=5)
