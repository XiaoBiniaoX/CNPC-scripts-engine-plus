"""Non-executing Python 3.15 analysis. No eval/exec or imports of inspected modules."""
import ast
import builtins
import copy
import inspect
import json
import sys
import sysconfig
import warnings
from pathlib import Path

FUNCTIONS = (ast.FunctionDef, ast.AsyncFunctionDef)
HOOKS = set("init tick tickfix interact damaged died killedEntity attack meleeAttack rangedAttack target targetLost timer update login logout chat keyPressed customGuiButton customGuiClosed customGuiScroll customGuiSlot dialog dialogOption dialogClose collide broken clicked placed harvest exploded rainFilled fallenUpon tossed pickedUp drop questStart questCompleted questTurnIn role trade projectileImpact projectileTick launched loaded unload render".split())
# Explicit Python 3.15 deprecations; this table is metadata, not imported objects.
DEPRECATED = {
    "profile": "使用 profiling.tracing（计划 3.17 移除）",
    "re.match": "3.15 软弃用，使用 re.prefixmatch",
    "asyncio.iscoroutinefunction": "使用 inspect.iscoroutinefunction",
    "asyncio.get_event_loop_policy": "asyncio policy 已弃用，使用 asyncio.Runner",
    "asyncio.set_event_loop_policy": "asyncio policy 已弃用，使用 asyncio.Runner",
    "sysconfig.expand_makefile_vars": "使用 sysconfig.get_paths(vars=...)",
    "webbrowser.MacOSXOSAScript": "使用 webbrowser.MacOS",
    "typing.ByteString": "使用 collections.abc.Buffer",
    "collections.abc.ByteString": "使用 collections.abc.Buffer",
    "ast.AST": "3.15 起不应实例化抽象 AST 节点",
    "ast.expr": "3.15 起不应实例化抽象 AST 节点",
    "ast.stmt": "3.15 起不应实例化抽象 AST 节点",
}
for _module in "argparse csv ctypes ctypes.macholib decimal http.server imaplib ipaddress json logging optparse pickle platform re socketserver tabnanny tarfile tkinter.font tkinter.ttk wsgiref.simple_server xml.etree.ElementTree xml.sax.expatreader xml.sax.handler zlib".split():
    for _attribute in ("__version__", "version", "VERSION"):
        DEPRECATED[_module + "." + _attribute] = "3.15 起弃用版本属性；使用 sys.version_info（decimal 使用 SPEC_VERSION）"
DEPRECATED["logging.__date__"] = "3.15 起弃用"


class Scope:
    def __init__(self, parent, kind):
        self.parent, self.kind = parent, kind
        self.bindings, self.reads, self.types = {}, set(), {}
        self.global_names, self.nonlocal_names = set(), set()
        self.star, self.dynamic = False, False
        self.coroutines, self.awaited = {}, set()

    def owner(self, name):
        if name in self.global_names and self.parent:
            owner = self
            while owner.parent:
                owner = owner.parent
            return owner
        if name in self.nonlocal_names and self.parent:
            return self.parent.owner(name)
        if name in self.bindings:
            return self
        if self.parent:
            parent = self.parent
            if self.kind in {"function", "comprehension"} and parent.kind == "class":
                parent = parent.parent
            return parent.owner(name) if parent else None
        return None


class Analyzer:
    def __init__(self, source, globals=(), roots=None, events=(), describe=None):
        self.source = source
        self.lines = source.splitlines(keepends=True) or [""]
        self.starts = [0]
        for line in self.lines:
            self.starts.append(self.starts[-1] + len(line))
        self.globals = set(globals) | {"log", "dump", "__name__", "__doc__", "__package__", "__builtins__"}
        self.roots, self.events = roots or {}, events
        self.describe_host = describe or (lambda name: {})
        self.metadata, self.modules = {}, {}
        self.findings, self.seen = [], set()
        self.scopes, self.scope = [], None
        self.parents, self.deferred = {}, []

    def emit(self, severity, code, node, message, length=None):
        line = min(max(getattr(node, "lineno", 1), 1), len(self.lines))
        # AST columns count UTF-8 bytes; the editor counts UTF-16 units.
        column = getattr(node, "col_offset", 0)
        text = self.lines[line - 1]
        prefix = text.encode("utf-8")[:column].decode("utf-8", "ignore")
        start = self.starts[line - 1] + len(prefix)
        endcol = getattr(node, "end_col_offset", column + 1)
        end = self.starts[line - 1] + len(text.encode("utf-8")[:endcol].decode("utf-8", "ignore"))
        if getattr(node, "end_lineno", line) != line:
            end = self.starts[line - 1] + len(text.rstrip("\r\n"))
        if length is not None:
            end = start + length
        offset = len(self.source[:start].encode("utf-16-le")) // 2
        span = max(1, len(self.source[start:max(start + 1, end)].encode("utf-16-le")) // 2)
        key = (severity, code, offset, message)
        if key not in self.seen:
            self.seen.add(key)
            self.findings.append(dict(severity=severity, code=code, offset=offset, length=span, message=message))

    def error(self, failure, code):
        node = ast.Constant(None)
        node.lineno = min(failure.lineno or 1, len(self.lines))
        line = self.lines[node.lineno - 1]
        col = max(0, (failure.offset or 1) - 1)
        node.col_offset = len(line[:col].encode("utf-8"))
        node.end_col_offset = node.col_offset + max(1, (getattr(failure, "end_offset", None) or col + 2) - col - 1)
        self.emit("ERROR", code, node, failure.msg)

    def parse(self):
        lines = list(self.lines)
        damaged = set()
        # ponytail: CPython has no recovering parser. Mask each broken statement in
        # a private copy, preserve source positions, then continue through later errors.
        while True:
            try:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", SyntaxWarning)
                    return ast.parse("".join(lines), filename="<cnpc-check>")
            except SyntaxError as failure:
                self.error(failure, "syntax")
                index = min(max((failure.lineno or 1) - 1, 0), len(lines) - 1)
                if index in damaged:
                    candidates = [i for i in range(index - 1, -1, -1) if i not in damaged and lines[i].strip()]
                    if not candidates:
                        return ast.Module(body=[], type_ignores=[])
                    index = candidates[0]
                damaged.add(index)
                line = lines[index]
                indent = line[:len(line) - len(line.lstrip(" \t"))]
                if isinstance(failure, (IndentationError, TabError)):
                    lines[index] = "\n"
                elif line.strip() == "pass":
                    lines[index] = "\n"
                else:
                    lines[index] = indent + "pass\n"
                    # A broken compound header also invalidates its suite. Do not
                    # report the artificial "unexpected indent" caused by repair.
                    if line.rstrip().endswith(":"):
                        for child in range(index + 1, len(lines)):
                            body = lines[child]
                            if body.strip() and len(body) - len(body.lstrip(" \t")) <= len(indent):
                                break
                            lines[child] = "\n"
                            damaged.add(child)

    def analyze(self):
        tree = self.parse()
        # Compile a separate AST copy repeatedly: compile catches semantic errors
        # that ast.parse accepts, without ever executing the resulting code object.
        compiled = copy.deepcopy(tree)
        attempted = set()
        while True:
            try:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", SyntaxWarning)
                    compile(compiled, "<cnpc-check>", "exec")
                break
            except SyntaxError as failure:
                self.error(failure, "compile")
                location = (failure.lineno, failure.offset, failure.msg)
                if location in attempted:
                    break
                attempted.add(location)
                candidates = [n for n in ast.walk(compiled) if isinstance(n, ast.stmt)
                              and getattr(n, "lineno", 0) <= (failure.lineno or 1) <= getattr(n, "end_lineno", 0)]
                if not candidates:
                    break
                victim = min(candidates, key=lambda n: (n.end_lineno - n.lineno, n.end_col_offset - n.col_offset))
                class Remove(ast.NodeTransformer):
                    def visit(self, node):
                        return ast.copy_location(ast.Pass(), node) if node is victim else super().visit(node)
                compiled = ast.fix_missing_locations(Remove().visit(compiled))
        for parent in ast.walk(tree):
            for child in ast.iter_child_nodes(parent):
                self.parents[child] = parent
        self.scope = Scope(None, "module")
        self.scopes.append(self.scope)
        self.collect(tree.body, self.scope)
        self.block(tree.body, set(self.globals) | set(self.roots))
        for node, parent in self.deferred:
            self.function(node, parent)
        self.unused()
        self.duplicates(tree)
        return sorted(self.findings, key=lambda f: ({"ERROR": 0, "WARN": 1, "INFO": 2}[f["severity"]], f["offset"], f["code"]))

    def collect(self, nodes, scope):
        class Bindings(ast.NodeVisitor):
            def visit_Name(self, node):
                if isinstance(node.ctx, (ast.Store, ast.Del)):
                    scope.bindings.setdefault(node.id, (node, "variable"))

            def visit_FunctionDef(self, node):
                scope.bindings.setdefault(node.name, (node, "function"))
                scope.types[node.name] = ("function", node)

            visit_AsyncFunctionDef = visit_FunctionDef

            def visit_ClassDef(self, node):
                scope.bindings.setdefault(node.name, (node, "class"))

            def visit_Import(self, node):
                for alias in node.names:
                    scope.bindings.setdefault(alias.asname or alias.name.split(".")[0], (alias, "import"))

            def visit_ImportFrom(self, node):
                for alias in node.names:
                    if alias.name == "*":
                        scope.star = True
                    else:
                        scope.bindings.setdefault(alias.asname or alias.name, (alias, "import"))

            def visit_Global(self, node):
                scope.global_names.update(node.names)

            def visit_Nonlocal(self, node):
                scope.nonlocal_names.update(node.names)

            def visit_ExceptHandler(self, node):
                if node.name:
                    scope.bindings.setdefault(node.name, (node, "variable"))
                self.generic_visit(node)

            def visit_MatchAs(self, node):
                if node.name:
                    scope.bindings.setdefault(node.name, (node, "variable"))
                self.generic_visit(node)

            visit_MatchStar = visit_MatchAs

            def visit_MatchMapping(self, node):
                if node.rest:
                    scope.bindings.setdefault(node.rest, (node, "variable"))
                self.generic_visit(node)

            def visit_Lambda(self, node):
                pass

            def visit_ListComp(self, node):
                pass

            visit_SetComp = visit_ListComp
            visit_DictComp = visit_ListComp
            visit_GeneratorExp = visit_ListComp
        visitor = Bindings()
        for node in nodes:
            visitor.visit(node)
        scope.bindings = {n: v for n, v in scope.bindings.items() if n not in scope.global_names | scope.nonlocal_names}

    def read(self, node, definite):
        name = node.id
        owner = self.scope.owner(name)
        if owner:
            owner.reads.add(name)
            if owner is self.scope and name not in definite and name not in self.globals:
                self.emit("WARN", "uninitialized", node, f"变量 {name} 可能未初始化")
            return owner.types.get(name)
        if name in self.globals or name in self.roots:
            return self.roots.get(name)
        if name in vars(builtins):
            value = vars(builtins)[name]
            return ("builtin", value)
        scope = self.scope
        while scope:
            if scope.star or scope.dynamic:
                return None
            scope = scope.parent
        self.emit("ERROR", "undefined", node, f"未定义名称 {name}")
        return None

    def bind(self, node, value, definite):
        if isinstance(node, ast.Name):
            owner = self.scope.owner(node.id) or self.scope
            owner.bindings.setdefault(node.id, (node, "variable"))
            owner.types[node.id] = value
            if isinstance(value, tuple) and value[0] == "coroutine":
                owner.coroutines[node.id] = node
            definite.add(node.id)
            if node.id in vars(builtins) and not node.id.startswith("_"):
                self.emit("INFO", "shadow-builtin", node, f"{node.id} 覆盖 Python 内置名称")
        elif isinstance(node, (ast.Tuple, ast.List)):
            for child in node.elts:
                self.bind(child, None, definite)
        elif isinstance(node, ast.Starred):
            self.bind(node.value, None, definite)
        else:
            self.expr(node, definite)

    def block(self, nodes, definite):
        definite = set(definite)
        stopped = False
        for node in nodes:
            if stopped:
                self.emit("WARN", "unreachable", node, "控制流已退出，此代码不可达")
            terminal = self.statement(node, definite)
            stopped = stopped or terminal
        return definite, stopped

    def merge_types(self, *paths):
        # A branch containing an unknown type keeps the result unknown.
        merged = {}
        for name in set().union(*(path.keys() for path in paths)):
            values = [path.get(name) for path in paths]
            if all(value == values[0] for value in values):
                merged[name] = values[0]
            elif all(isinstance(value, (str, frozenset)) for value in values):
                merged[name] = frozenset(item for value in values for item in ([value] if isinstance(value, str) else value))
        self.scope.types = merged

    def statement(self, node, definite):
        if isinstance(node, FUNCTIONS):
            for decorator in node.decorator_list:
                self.expr(decorator, definite)
            for default in node.args.defaults + [v for v in node.args.kw_defaults if v is not None]:
                self.expr(default, definite)
                if isinstance(default, (ast.List, ast.Dict, ast.Set)) or (isinstance(default, ast.Call) and isinstance(default.func, ast.Name) and default.func.id in {"list", "dict", "set"}):
                    self.emit("WARN", "mutable-default", default, "可变默认参数会被多次调用共享")
            self.bind(ast.copy_location(ast.Name(node.name, ast.Store()), node), ("function", node), definite)
            self.deferred.append((node, self.scope))
        elif isinstance(node, ast.ClassDef):
            for expr in node.bases + node.decorator_list + [k.value for k in node.keywords]:
                self.expr(expr, definite)
            self.bind(ast.copy_location(ast.Name(node.name, ast.Store()), node), None, definite)
            parent = self.scope
            self.scope = Scope(parent, "class")
            self.scopes.append(self.scope)
            self.collect(node.body, self.scope)
            self.block(node.body, {"__module__", "__qualname__"})
            self.scope = parent
        elif isinstance(node, (ast.Import, ast.ImportFrom)):
            self.imports(node, definite)
        elif isinstance(node, (ast.Assign, ast.AnnAssign, ast.NamedExpr)):
            value = self.expr(node.value, definite) if node.value else None
            for target in node.targets if isinstance(node, ast.Assign) else [node.target]:
                if node.value:
                    self.bind(target, value, definite)
        elif isinstance(node, ast.AugAssign):
            self.expr(node.target, definite, force_read=True)
            self.expr(node.value, definite)
            self.bind(node.target, None, definite)
        elif isinstance(node, ast.If):
            self.expr(node.test, definite)
            before = dict(self.scope.types)
            left, left_end = self.block(node.body, definite)
            left_types = dict(self.scope.types)
            self.scope.types = dict(before)
            right, right_end = self.block(node.orelse, definite)
            self.merge_types(left_types, self.scope.types)
            active = [values for values, end in [(left, left_end), (right, right_end)] if not end]
            if active:
                definite.update(set.intersection(*active))
            return left_end and right_end
        elif isinstance(node, (ast.For, ast.AsyncFor, ast.While)):
            before = dict(self.scope.types)
            if isinstance(node, ast.While):
                self.expr(node.test, definite)
                if self.constant_true(node.test) and not self.has_exit(node.body):
                    self.emit("WARN", "infinite-loop", node.test, "while 条件恒真，循环体没有明显退出条件")
                bodydef = set(definite)
            else:
                self.expr(node.iter, definite)
                bodydef = set(definite)
                self.bind(node.target, None, bodydef)
            self.block(node.body, bodydef)
            self.block(node.orelse, definite)
            self.merge_types(before, self.scope.types)
        elif isinstance(node, (ast.Try, ast.TryStar)):
            before = dict(self.scope.types)
            body, ended = self.block(node.body, definite)
            successful, success_end = self.block(node.orelse, body)
            paths = [] if ended or success_end else [successful]
            type_paths = [dict(self.scope.types)]
            for handler in node.handlers:
                self.scope.types = dict(before)
                if handler.type:
                    self.expr(handler.type, definite)
                caught = set(definite)
                if handler.name:
                    caught.add(handler.name)
                values, end = self.block(handler.body, caught)
                if handler.name:
                    values.discard(handler.name)
                if not end:
                    paths.append(values)
                    type_paths.append(dict(self.scope.types))
                if all(isinstance(item, ast.Pass) or (isinstance(item, ast.Expr) and isinstance(item.value, ast.Constant)) for item in handler.body):
                    self.emit("WARN", "swallowed-exception", handler, "异常被直接吞掉，未记录或重新抛出")
            if paths:
                definite.update(set.intersection(*paths))
            self.merge_types(*type_paths)
            final, final_end = self.block(node.finalbody, definite)
            definite.update(final)
            return final_end or not paths
        elif isinstance(node, (ast.With, ast.AsyncWith)):
            for item in node.items:
                self.expr(item.context_expr, definite)
                if item.optional_vars:
                    self.bind(item.optional_vars, None, definite)
            values, end = self.block(node.body, definite)
            definite.update(values)
            return end
        elif isinstance(node, ast.Match):
            self.expr(node.subject, definite)
            before = dict(self.scope.types)
            type_paths = [before]
            for case in node.cases:
                self.scope.types = dict(before)
                bound = set(definite)
                for part in ast.walk(case.pattern):
                    if isinstance(part, (ast.MatchAs, ast.MatchStar)) and part.name:
                        bound.add(part.name)
                    if isinstance(part, ast.MatchMapping) and part.rest:
                        bound.add(part.rest)
                if case.guard:
                    self.expr(case.guard, bound)
                self.block(case.body, bound)
                type_paths.append(dict(self.scope.types))
            self.merge_types(*type_paths)
        elif isinstance(node, ast.TypeAlias):
            self.bind(node.name, None, definite)
        elif isinstance(node, (ast.Return, ast.Raise, ast.Break, ast.Continue)):
            if isinstance(node, ast.Return) and isinstance(node.value, ast.Name):
                owner = self.scope.owner(node.value.id)
                if owner:
                    owner.awaited.add(node.value.id)
            for child in ast.iter_child_nodes(node):
                self.expr(child, definite)
            return True
        elif isinstance(node, ast.Delete):
            for target in node.targets:
                if isinstance(target, ast.Name):
                    self.read(target, definite)
                    definite.discard(target.id)
                else:
                    self.expr(target, definite)
        elif not isinstance(node, (ast.Global, ast.Nonlocal, ast.Pass)):
            for child in ast.iter_child_nodes(node):
                self.expr(child, definite)
        return False

    @staticmethod
    def constant_true(node):
        if isinstance(node, ast.Constant):
            return bool(node.value)
        if isinstance(node, ast.UnaryOp) and isinstance(node.op, ast.Not) and isinstance(node.operand, ast.Constant):
            return not node.operand.value
        return isinstance(node, ast.Compare) and len(node.ops) == 1 and isinstance(node.ops[0], ast.Eq) and isinstance(node.left, ast.Constant) and isinstance(node.comparators[0], ast.Constant) and node.left.value == node.comparators[0].value

    @staticmethod
    def has_exit(nodes):
        for node in nodes:
            if isinstance(node, (ast.Break, ast.Return, ast.Raise)):
                return True
            if isinstance(node, FUNCTIONS + (ast.ClassDef, ast.Lambda, ast.For, ast.AsyncFor, ast.While)):
                continue
            if Analyzer.has_exit(list(ast.iter_child_nodes(node))):
                return True
        return False

    def function(self, node, parent):
        previous = self.scope
        enclosing = []
        outer = parent
        while outer:
            enclosing.append((outer, dict(outer.types)))
            outer = outer.parent
        self.scope = Scope(parent, "function")
        self.scopes.append(self.scope)
        args = node.args
        parameters = args.posonlyargs + args.args + args.kwonlyargs + ([args.vararg] if args.vararg else []) + ([args.kwarg] if args.kwarg else [])
        for param in parameters:
            self.scope.bindings[param.arg] = (param, "parameter")
            if param.arg in vars(builtins) and not param.arg.startswith("_"):
                self.emit("INFO", "shadow-builtin", param, f"{param.arg} 覆盖 Python 内置名称")
            if param.annotation:
                self.scope.types[param.arg] = self.annotation(param.annotation)
        if parent.kind == "class":
            self.scope.bindings["__class__"] = (node, "parameter")
        for param in node.type_params:
            self.scope.bindings[param.name] = (param, "parameter")
        if parameters and node.name in HOOKS and not parameters[0].annotation:
            hook = {"tick": "update", "kill": "killedentity", "targetLost": "targetlost"}.get(node.name, node.name).lower()
            matches = ["J:" + event for event in self.events if event.rsplit("$", 1)[-1].lower().removesuffix("event") == hook]
            if matches:
                self.scope.types[parameters[0].arg] = frozenset(matches)
        self.collect(node.body, self.scope)
        self.block(node.body, {param.arg for param in parameters} | {param.name for param in node.type_params} | {"__class__"})
        size = node.end_lineno - node.lineno + 1
        def nesting(current, depth=0):
            if current is not node and isinstance(current, FUNCTIONS + (ast.ClassDef, ast.Lambda)):
                return depth
            extra = isinstance(current, (ast.If, ast.For, ast.While, ast.Try, ast.With, ast.Match, ast.AsyncFor, ast.AsyncWith))
            return max([depth] + [nesting(child, depth + extra) for child in ast.iter_child_nodes(current)])
        deep = nesting(node)
        if size > 80 or deep > 5:
            self.emit("INFO", "long-function", node, f"函数 {node.name} 共 {size} 行，最大嵌套 {deep} 层（建议 ≤80 行/5 层）")
        for outer, types in enclosing:
            outer.types = types
        self.scope = previous

    def annotation(self, node):
        if isinstance(node, ast.Name):
            owner = self.scope.owner(node.id)
            value = owner.types.get(node.id) if owner else None
            if isinstance(value, str) and value.startswith("T:"):
                return "J:" + value[2:]
        return None

    def metadata_for(self, name):
        if name not in self.metadata:
            self.metadata[name] = self.describe_host(name)
        return self.metadata[name]

    def module(self, name):
        if name in self.modules:
            return self.modules[name]
        if name.split(".")[0] not in sys.stdlib_module_names:
            self.modules[name] = None
            return None
        root = Path(sysconfig.get_path("stdlib"))
        path = root.joinpath(*name.split("."))
        source = path.with_suffix(".py") if path.with_suffix(".py").is_file() else path / "__init__.py"
        # Builtin/extension modules have no source. Unknown members stay unknown.
        if not source.is_file():
            self.modules[name] = None
            return None
        try:
            tree = ast.parse(source.read_text(encoding="utf-8-sig"))
        except (OSError, UnicodeError, SyntaxError):
            self.modules[name] = None
            return None
        exports = {}
        dynamic = False
        for node in tree.body:
            if isinstance(node, FUNCTIONS):
                exports[node.name] = ("function", node)
                dynamic |= node.name == "__getattr__"
            elif isinstance(node, ast.ClassDef):
                exports[node.name] = None
            elif isinstance(node, ast.ImportFrom):
                dynamic |= node.level > 0 or any(alias.name == "*" for alias in node.names)
                for alias in node.names:
                    exports[alias.asname or alias.name] = "P:" + (node.module or "") + "." + alias.name
            elif isinstance(node, ast.Import):
                for alias in node.names:
                    exports[alias.asname or alias.name.split(".")[0]] = "P:" + alias.name
            elif isinstance(node, (ast.Assign, ast.AnnAssign)):
                for target in node.targets if isinstance(node, ast.Assign) else [node.target]:
                    if isinstance(target, ast.Name):
                        exports[target.id] = None
            elif isinstance(node, (ast.If, ast.Try)):
                dynamic = True
        self.modules[name] = (exports, dynamic)
        return self.modules[name]

    def imports(self, node, definite):
        for alias in node.names:
            if alias.name == "*":
                continue
            full = alias.name if isinstance(node, ast.Import) else ((node.module or "") + "." + alias.name).strip(".")
            name = alias.asname or (alias.name.split(".")[0] if isinstance(node, ast.Import) else alias.name)
            top = full.split(".")[0]
            value = None
            if top == "cnpc_async":
                value = "P:" + full
            elif top in sys.stdlib_module_names:
                value = "P:" + (full if alias.asname or isinstance(node, ast.ImportFrom) else top)
                if full in DEPRECATED or top in DEPRECATED:
                    self.emit("INFO", "deprecated", alias, f"{full}：{DEPRECATED.get(full, DEPRECATED.get(top))}")
            else:
                data = self.metadata_for(full)
                if "name" in data:
                    value = "T:" + data["name"]
                elif data.get("package"):
                    value = "Q:" + (full if alias.asname or isinstance(node, ast.ImportFrom) else top)
                else:
                    package = self.metadata_for(node.module or "") if isinstance(node, ast.ImportFrom) else {}
                    if package.get("package"):
                        self.emit("ERROR", "api-missing", alias, f"Java 包 {node.module} 中不存在 {alias.name}")
                    else:
                        self.emit("INFO", "external-dependency", alias, f"无法在不导入执行模块的前提下确认外部依赖 {full}")
            self.scope.types[name] = value
            definite.add(name)
            if name in vars(builtins) and not name.startswith("_"):
                self.emit("INFO", "shadow-builtin", alias, f"{name} 覆盖 Python 内置名称")

    def expr(self, node, definite, force_read=False):
        if node is None:
            return None
        if isinstance(node, ast.Name):
            return self.read(node, definite) if isinstance(node.ctx, ast.Load) or force_read else None
        if isinstance(node, ast.Constant):
            return ("value", type(node.value))
        if isinstance(node, ast.Attribute):
            owner = self.expr(node.value, definite)
            return self.member(owner, node.attr, node)
        if isinstance(node, ast.Call):
            function = self.expr(node.func, definite)
            for arg in node.args:
                self.expr(arg, definite)
            for kw in node.keywords:
                self.expr(kw.value, definite)
            if isinstance(node.func, ast.Name) and node.func.id in {"exec", "eval"}:
                self.scope.dynamic = True
            if isinstance(node.func, ast.Attribute) and node.func.attr in {"run", "create_task", "ensure_future", "gather", "wait"}:
                for arg in node.args:
                    if isinstance(arg, ast.Name):
                        owner = self.scope.owner(arg.id)
                        if owner:
                            owner.awaited.add(arg.id)
            if isinstance(function, tuple) and function[0] == "function":
                target = function[1]
                # Decorators can replace a function and its signature.
                if not target.decorator_list:
                    self.arguments(node, target.args)
                if isinstance(target, ast.AsyncFunctionDef):
                    parent = self.parents.get(node)
                    if isinstance(parent, ast.Expr):
                        self.emit("WARN", "unawaited", node, f"async 函数 {target.name} 返回的协程未等待或调度")
                    return ("coroutine", target.name)
            if isinstance(function, tuple) and function[0] == "builtin":
                try:
                    signature = inspect.signature(function[1])
                except (TypeError, ValueError):
                    signature = None
                if signature and not any(isinstance(a, ast.Starred) for a in node.args) and all(k.arg for k in node.keywords):
                    try:
                        signature.bind(*[None for _ in node.args], **{k.arg: None for k in node.keywords})
                    except TypeError as failure:
                        self.emit("ERROR", "arguments", node, str(failure))
                if isinstance(function[1], type):
                    return ("value", function[1])
            if isinstance(function, tuple) and function[0] == "method":
                overloads = function[1]
                if not any(isinstance(arg, ast.Starred) for arg in node.args) and all(k.arg for k in node.keywords):
                    valid = [s for s in overloads if (len(node.args) >= len(s["params"]) - 1 if s.get("varargs") else len(node.args) == len(s["params"])) and not node.keywords]
                    if not valid:
                        self.emit("ERROR", "api-arguments", node, "Java 调用参数数量与公共重载均不匹配（Java 参数使用位置传参）")
                    overloads = valid or overloads
                if any(s.get("deprecated") for s in overloads):
                    self.emit("INFO", "deprecated", node.func, "使用了标有 @Deprecated 的 Java API")
                return frozenset("V:" + s["python"] if s.get("python") else "J:" + s.get("type", "void") for s in overloads)
            if isinstance(function, str) and function.startswith("T:"):
                data = self.metadata_for(function[2:])
                constructors = data.get("constructors", [])
                if constructors:
                    self.check_java_count(node, constructors)
                return "J:" + function[2:]
            if isinstance(function, str) and function.startswith("P:"):
                path = function[2:]
                if path in DEPRECATED:
                    self.emit("INFO", "deprecated", node.func, f"{path}：{DEPRECATED[path]}")
                if path.startswith("hashlib.") and any(kw.arg == "string" for kw in node.keywords):
                    self.emit("INFO", "deprecated", node, "3.15 起弃用 hashlib 的 string= 参数；初始数据请按位置传入")
                if path == "cnpc_async.submit":
                    return "A:task"
                module, _, name = path.rpartition(".")
                data = self.module(module)
                target = data[0].get(name) if data else None
                if isinstance(target, tuple) and target[0] == "function" and not target[1].decorator_list:
                    self.arguments(node, target[1].args)
            return None
        if isinstance(node, ast.NamedExpr):
            value = self.expr(node.value, definite)
            self.bind(node.target, value, definite)
            return value
        if isinstance(node, ast.Lambda):
            for default in node.args.defaults + [value for value in node.args.kw_defaults if value is not None]:
                self.expr(default, definite)
            previous = self.scope
            self.scope = Scope(previous, "function")
            args = node.args.posonlyargs + node.args.args + node.args.kwonlyargs
            for arg in args + ([node.args.vararg] if node.args.vararg else []) + ([node.args.kwarg] if node.args.kwarg else []):
                self.scope.bindings[arg.arg] = (arg, "parameter")
            self.expr(node.body, set(self.scope.bindings))
            self.scope = previous
            return None
        if isinstance(node, ast.BoolOp):
            self.expr(node.values[0], definite)
            for value in node.values[1:]:
                self.expr(value, set(definite))
            return None
        if isinstance(node, ast.IfExp):
            self.expr(node.test, definite)
            self.expr(node.body, set(definite))
            self.expr(node.orelse, set(definite))
            return None
        if isinstance(node, (ast.ListComp, ast.SetComp, ast.DictComp, ast.GeneratorExp)):
            previous = self.scope
            self.scope = Scope(previous, "comprehension")
            inner = set()
            for generator in node.generators:
                self.expr(generator.iter, inner)
                self.bind(generator.target, None, inner)
                for condition in generator.ifs:
                    self.expr(condition, inner)
            for part in [node.key, node.value] if isinstance(node, ast.DictComp) else [node.elt]:
                self.expr(part, inner)
            self.scope = previous
            return None
        if isinstance(node, ast.Compare):
            values = [node.left] + node.comparators
            for i, operation in enumerate(node.ops):
                if isinstance(operation, (ast.Is, ast.IsNot)) and any(isinstance(value, ast.Constant) and value.value is not None and not isinstance(value.value, bool) for value in values[i:i + 2]):
                    self.emit("WARN", "identity-comparison", node, "普通值比较应使用 == / !=，is 用于对象身份")
        if isinstance(node, ast.Await):
            if isinstance(node.value, ast.Name):
                owner = self.scope.owner(node.value.id)
                if owner:
                    owner.awaited.add(node.value.id)
            self.expr(node.value, definite)
            return None
        if isinstance(node, (ast.List, ast.Tuple, ast.Dict, ast.Set)):
            for child in ast.iter_child_nodes(node):
                self.expr(child, definite)
            return ("value", {ast.List: list, ast.Tuple: tuple, ast.Dict: dict, ast.Set: set}[type(node)])
        for child in ast.iter_child_nodes(node):
            self.expr(child, definite)
        return None

    def member(self, owner, name, node):
        if isinstance(owner, str) and owner.startswith("P:"):
            path = owner[2:] + "." + name
            if path in DEPRECATED:
                self.emit("INFO", "deprecated", node, f"{path}：{DEPRECATED[path]}")
        if isinstance(owner, frozenset):
            values = [self.member_one(value, name) for value in owner]
            known = [value for value, missing in values if not missing]
            if values and all(missing for value, missing in values):
                self.emit("ERROR", "api-missing", node, f"已知 API 类型均不存在成员 {name}")
            if known and all(value == known[0] for value in known):
                return known[0]
            if known and all(isinstance(value, tuple) and value[0] == "method" for value in known):
                return ("method", [method for value in known for method in value[1]])
            if known and all(isinstance(value, (str, frozenset)) for value in known):
                return frozenset(item for value in known for item in ([value] if isinstance(value, str) else value))
            return None
        value, missing = self.member_one(owner, name)
        if missing:
            self.emit("ERROR", "api-missing", node, f"已知 API {owner} 不存在成员 {name}")
        return value

    def member_one(self, owner, name):
        if isinstance(owner, tuple) and owner[0] == "value":
            return (None, not hasattr(owner[1], name))
        if owner == "A:task":
            return (None, name not in {"done", "cancel", "result"})
        if not isinstance(owner, str):
            return None, False
        if owner.startswith("V:"):
            return None, not hasattr({"list": list, "dict": dict}[owner[2:]], name)
        if owner.startswith("P:"):
            module = self.module(owner[2:])
            path = owner[2:] + "." + name
            if path in DEPRECATED:
                return "P:" + path, False
            return "P:" + path, bool(module and not module[1] and name not in module[0])
        if owner.startswith("Q:"):
            path = owner[2:] + "." + name
            data = self.metadata_for(path)
            return ("T:" + path if "name" in data else "Q:" + path), not ("name" in data or data.get("package"))
        if not owner.startswith(("J:", "T:")):
            return None, False
        if owner == "J:java.lang.Object":
            return None, False
        if owner.startswith("J:"):
            scalar = {"java.lang.String": str, "char": str, "java.lang.Character": str,
                      "boolean": bool, "java.lang.Boolean": bool,
                      "byte": int, "short": int, "int": int, "long": int,
                      "java.lang.Byte": int, "java.lang.Short": int, "java.lang.Integer": int, "java.lang.Long": int,
                      "float": float, "double": float, "java.lang.Float": float, "java.lang.Double": float}
            if owner[2:] in scalar:
                return None, not hasattr(scalar[owner[2:]], name)
        data = self.metadata_for(owner[2:])
        if "name" not in data:
            return None, False
        field = data.get("fields", {}).get(name)
        if field and (not owner.startswith("T:") or field.get("static")):
            return "J:" + field["type"], False
        methods = [m for m in data.get("methods", {}).get(name, []) if not owner.startswith("T:") or m.get("static")]
        if methods:
            return ("method", methods), False
        if name in data.get("nested", {}):
            return "T:" + data["nested"][name], False
        if name == "class_" and owner.startswith("T:"):
            return "J:java.lang.Class", False
        return None, True

    def arguments(self, call, args):
        positional = [arg.arg for arg in args.posonlyargs + args.args]
        required = set(positional[:len(positional) - len(args.defaults)]) | {arg.arg for arg, default in zip(args.kwonlyargs, args.kw_defaults) if default is None}
        supplied = set()
        unknown = any(isinstance(arg, ast.Starred) for arg in call.args) or any(kw.arg is None for kw in call.keywords)
        count = sum(not isinstance(arg, ast.Starred) for arg in call.args)
        issues = []
        if count > len(positional) and not args.vararg:
            issues.append(f"位置参数过多（最多 {len(positional)} 个）")
        supplied.update(positional[:count])
        for keyword in call.keywords:
            name = keyword.arg
            if name is None:
                continue
            if args.kwarg and name in [arg.arg for arg in args.posonlyargs]:
                continue
            if name in supplied:
                issues.append(f"参数 {name} 重复传入")
            if name in [arg.arg for arg in args.posonlyargs] and not args.kwarg:
                issues.append(f"{name} 只能按位置传入")
            elif name not in positional + [arg.arg for arg in args.kwonlyargs] and not args.kwarg:
                issues.append(f"不存在关键字参数 {name}")
            supplied.add(name)
        missing = required - supplied
        if missing:
            issues.append("缺少参数 " + ", ".join(sorted(missing)))
        if issues:
            self.emit("WARN" if unknown else "ERROR", "call-suspicious" if unknown else "arguments", call, "；".join(issues) + ("；存在 *args/**kwargs，无法完全确认" if unknown else ""))

    def check_java_count(self, node, choices):
        if any(isinstance(arg, ast.Starred) for arg in node.args) or any(kw.arg is None for kw in node.keywords):
            return
        if node.keywords or not any(len(node.args) >= len(s["params"]) - 1 if s.get("varargs") else len(node.args) == len(s["params"]) for s in choices):
            self.emit("ERROR", "api-arguments", node, "Java 构造器参数数量与公共重载均不匹配")

    def unused(self):
        for scope in self.scopes:
            for name, node in scope.coroutines.items():
                if name not in scope.awaited:
                    self.emit("WARN", "unawaited", node, f"协程 {name} 创建后未等待或调度")
            for name, (node, kind) in scope.bindings.items():
                if name in scope.reads or name.startswith("_") or kind in {"parameter", "class"}:
                    continue
                if scope.kind == "class" or (kind == "function" and name in HOOKS):
                    continue
                if scope.dynamic:
                    continue
                code = {"import": "unused-import", "function": "unused-function", "variable": "unused-variable"}[kind]
                self.emit("INFO", code, node, f"{name} 没有发现静态读取/引用（动态调用无法确认）")

    def duplicates(self, tree):
        # ponytail: exact normalized statements catch renamed local blocks; no
        # quadratic fuzzy comparisons. Three consecutive substantive statements.
        groups = {}
        class Normalize(ast.NodeTransformer):
            def __init__(self):
                self.names = {}
            def visit_Name(self, node):
                if node.id not in vars(builtins):
                    node.id = self.names.setdefault(node.id, f"v{len(self.names)}")
                return node
        for parent in ast.walk(tree):
            for field, body in ast.iter_fields(parent):
                if not isinstance(body, list) or len(body) < 3 or not all(isinstance(n, ast.stmt) for n in body):
                    continue
                for index in range(len(body) - 2):
                    chunk = body[index:index + 3]
                    if any(isinstance(n, FUNCTIONS + (ast.ClassDef, ast.Import, ast.ImportFrom, ast.Pass)) for n in chunk):
                        continue
                    if sum(1 for node in chunk for _ in ast.walk(node)) < 18:
                        continue
                    normalized = Normalize().visit(copy.deepcopy(ast.Module(body=chunk, type_ignores=[])))
                    key = ast.dump(normalized, include_attributes=False)
                    previous = groups.get(key)
                    if previous is None:
                        groups[key] = chunk[0]
                    elif chunk[0].lineno > previous.end_lineno:
                        self.emit("INFO", "duplicate-code", chunk[0], f"与第 {previous.lineno} 行起的代码块高度相似")


def main():
    request = json.loads(sys.stdin.readline())
    def describe(name):
        print(json.dumps(dict(kind="describe", name=name)), flush=True)
        return json.loads(sys.stdin.readline())
    analyzer = Analyzer(request["text"], request.get("globals", ()), request.get("roots"), request.get("events", ()), describe)
    print(json.dumps(dict(kind="result", version=sys.version.split()[0], findings=analyzer.analyze()), ensure_ascii=True), flush=True)


if __name__ == "__main__":
    main()
