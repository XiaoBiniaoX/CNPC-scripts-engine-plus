"""CPython 3.15 worker. The protocol uses stdin/stdout; script output is captured."""
import concurrent.futures
import contextlib
import io
import importlib.abc
import importlib.machinery
import json
import sys
import threading
import traceback
import types

_input = sys.stdin
_output = sys.stdout
_event_thread = threading.get_ident()
_callbacks = {}
_callback_ids = {}


def _send(message):
    _output.write(json.dumps(message, ensure_ascii=True, allow_nan=False) + "\n")
    _output.flush()


def _encode(value):
    if isinstance(value, JavaType):
        return {"$type": value._name}
    if isinstance(value, JavaObject):
        return {"$java": value._id}
    if value is None or isinstance(value, (str, int, float, bool)):
        return value
    if callable(value) or (isinstance(value, dict) and any(callable(item) for item in value.values())):
        reference = _callback_ids.setdefault(id(value), len(_callbacks) + 1)
        _callbacks[reference] = value
        return {"$callback": reference}
    if isinstance(value, (list, tuple)):
        return [_encode(item) for item in value]
    if isinstance(value, dict) and all(isinstance(key, str) for key in value):
        return {key: _encode(item) for key, item in value.items()}
    raise TypeError(f"Cannot pass {type(value).__name__} to Java; use data or a current-event CNPC object")


def _decode(value):
    if isinstance(value, dict):
        if "$java" in value:
            return JavaObject(value["$java"])
        if "$method" in value:
            target, name = value.get("$target", 0), value["$method"]
            owner = {"type": value["$type"]} if "$type" in value else {}
            return lambda *args: _rpc(target, "call", name, args=_encode(args), **owner)
        if "$type" in value:
            return JavaType(value["$type"])
        if "$package" in value:
            return importlib.import_module(value["$package"])
        return {key: _decode(item) for key, item in value.items()}
    if isinstance(value, list):
        return [_decode(item) for item in value]
    return value


def _rpc(target, operation, name, **payload):
    if threading.get_ident() != _event_thread:
        raise RuntimeError("CNPC API access is forbidden in background threads; return data and use the next server event")
    _send(dict(kind="rpc", target=target, op=operation, name=name, **payload))
    line = _input.readline()
    if not line:
        raise EOFError("Java host closed")
    reply = json.loads(line)
    while reply.get("kind") in {"callback", "run"}:
        if reply["kind"] == "callback":
            _run_callback(reply)
        else:
            _run_request(reply)
        reply = json.loads(_input.readline())
    if "error" in reply:
        raise RuntimeError(reply["error"])
    return _decode(reply.get("value"))


class JavaObject:
    __slots__ = ("_id",)

    def __init__(self, reference):
        object.__setattr__(self, "_id", reference)

    def __getattr__(self, name):
        if name.startswith("_"):
            raise AttributeError(name)
        return _rpc(self._id, "get", name)

    def __setattr__(self, name, value):
        _rpc(self._id, "set", name, value=_encode(value))

    def __call__(self, *values):
        return _rpc(self._id, "call", "apply", args=_encode(values))

    def __len__(self):
        return _rpc(self._id, "length", "")

    def __getitem__(self, index):
        return _rpc(self._id, "index", "", index=index)

    def __setitem__(self, index, value):
        _rpc(self._id, "index_set", "", index=index, value=_encode(value))

    def __repr__(self):
        return f"<CNPC object {self._id}; current event only>"


class JavaType:
    def __init__(self, name):
        object.__setattr__(self, "_name", name)

    def __getattr__(self, name):
        if name.startswith("_"):
            raise AttributeError(name)
        return _rpc(0, "get", name, type=self._name)

    def __setattr__(self, name, value):
        _rpc(0, "set", name, type=self._name, value=_encode(value))

    def __call__(self, *args):
        return _rpc(0, "construct", "", type=self._name, args=_encode(args))

    def __repr__(self):
        return f"<Java class {self._name}>"


class _JavaPackage(types.ModuleType):
    def __getattr__(self, name):
        if name.startswith("_"):
            raise AttributeError(name)
        try:
            value = _rpc(0, "import", self.__name__ + "." + name)
        except RuntimeError as error:
            raise ImportError(str(error)) from error
        setattr(self, name, value)
        return value


class _JavaImports(importlib.abc.MetaPathFinder, importlib.abc.Loader):
    def find_spec(self, fullname, path=None, target=None):
        if _rpc(0, "package", fullname):
            return importlib.machinery.ModuleSpec(fullname, self, is_package=True)
        return None

    def create_module(self, spec):
        return _JavaPackage(spec.name)

    def exec_module(self, module):
        pass


# Native Python resolution wins. No custom source module is executed by the checker.
sys.meta_path.append(_JavaImports())


def _run_callback(request):
    reply = {"kind": "callback_result"}
    capture = _Output()
    try:
        with _invocation_bindings(_decode(request.get("globals", {})), "globals" in request), \
                contextlib.redirect_stdout(capture), contextlib.redirect_stderr(capture):
            function = _callbacks[request["id"]]
            if isinstance(function, dict):
                function = function[request["method"]]
            reply["value"] = _encode(function(*_decode(request["args"])))
    except BaseException as error:
        reply.update(_failure(error))
    reply["output"] = "".join(capture.parts)
    _send(reply)


class _Output(io.TextIOBase):
    def __init__(self):
        self.parts = []
        self.remaining = 65536

    def write(self, value):
        if self.remaining:
            self.parts.append(value[:self.remaining])
        self.remaining = max(0, self.remaining - len(value))
        return len(value)

    def flush(self):
        pass


_pool = concurrent.futures.ThreadPoolExecutor(max_workers=2, thread_name_prefix="CNPC data")
_slots = threading.BoundedSemaphore(32)


class _Task:
    def __init__(self, future):
        self._future = future

    def done(self):
        return self._future.done()

    def cancel(self):
        return self._future.cancel()

    def result(self):
        if not self.done():
            raise RuntimeError("Task is pending; check done() from a later tick/timer event")
        return self._future.result()


def _submit(function, snapshot):
    if threading.get_ident() != _event_thread:
        raise RuntimeError("Create tasks from a server event")
    # Deliberately do not use _encode: live Java handles must never become snapshots.
    copied = json.loads(json.dumps(snapshot, ensure_ascii=True, allow_nan=False))
    if not _slots.acquire(blocking=False):
        raise RuntimeError("At most 32 async tasks may be queued per script tab")

    def work():
        result = function(copied)
        return json.loads(json.dumps(result, ensure_ascii=True, allow_nan=False))

    future = _pool.submit(work)
    future.add_done_callback(lambda _: _slots.release())
    return _Task(future)


_async_module = types.ModuleType("cnpc_async")
_async_module.submit = _submit
sys.modules["cnpc_async"] = _async_module
_scope = {"__name__": "__cnpc_script__"}
_missing = object()


@contextlib.contextmanager
def _invocation_bindings(values, clear_event=True):
    previous = {name: _scope.get(name, _missing) for name in {*values, "event"}}
    if clear_event:
        _scope.pop("event", None)
    _scope.update(values)
    try:
        yield
    finally:
        for name, value in previous.items():
            if value is _missing:
                _scope.pop(name, None)
            else:
                _scope[name] = value


def _failure(error):
    result = {"error": traceback.format_exc()}
    if isinstance(error, SyntaxError) and error.filename == "<cnpc-python315>":
        prefix = (error.text or "")[:max(0, (error.offset or 1) - 1)]
        result.update(line=error.lineno or 0, column=len(prefix.encode("utf-16-le")) // 2 + 1)
    else:
        frames = [frame for frame in traceback.extract_tb(error.__traceback__) if frame.filename == "<cnpc-python315>"]
        if frames:
            result.update(line=frames[-1].lineno, column=1)
    return result


# Keep background print() away from the protocol even between server events.
sys.stdout = sys.stderr = _Output()
_send({"kind": "ready", "version": ".".join(map(str, sys.version_info[:3]))})

def _run_request(_request):
    _capture = _Output()
    _reply = {"kind": "result", "missing": False}
    try:
        if _request["kind"] not in {"load", "run"}:
            raise ValueError("Unknown request")
        with contextlib.redirect_stdout(_capture), contextlib.redirect_stderr(_capture):
            if _request["kind"] == "load":
                _scope.update(_decode(_request["globals"]))
                exec(compile(_request["code"], "<cnpc-python315>", "exec"), _scope)
            else:
                with _invocation_bindings(_decode(_request["globals"])):
                    _function = _scope.get(_request["function"])
                    if _function is None:
                        _reply["missing"] = True
                    else:
                        _function(_decode(_request["event"]))
    except BaseException as _error:
        _reply.update(_failure(_error))
    _reply["output"] = "".join(_capture.parts)
    _send(_reply)

for _line in _input:
    _request = json.loads(_line)
    if _request["kind"] == "callback":
        _run_callback(_request)
    else:
        _run_request(_request)

_pool.shutdown(wait=False, cancel_futures=True)
