# 独立 ES2024 模块

引擎名为 **ES2024 (GraalJS)**，关联脚本扩展名为 `.es2024.js`。使用 GraalJS **24.1.2**，在 Minecraft 1.21.1 的 Java 21 上解释运行，显式设置 `js.ecmascript-version=2024`，包含 ES5、ES2015 至 ES2023 的标准语法。未开启 Nashorn 兼容模式，不改写原引擎或旧页签。

引擎内部直接使用 Polyglot API，由本项目 `LanguageEngine` 工厂接入目标 CNPC 的 JSR-223 执行链；不包含上游 `js-scriptengine`、Node.js、可选优化编译器或平台原生库。八份必要依赖由 `prepare-dependencies.py` 获取并核对发布的 SHA1，固定 SHA256 在 `dependencies.json`，Gradle 全部内嵌。运行时不下载库；使用 Minecraft 的 Java 21 即可。

执行器为每个页签创建独立 Context，接收 CNPC 的全部 globals。Class 绑定通过 `Java.type` 转换为静态类入口，`log`/`dump` 保留可调用形式；其他注册对象直接传递。开放 Java/IO 等运行能力。`Java.type` 使用 NeoForge 模组加载器，公共成员、事件字段、Java 函数式接口适配遵守 GraalJS 的宿主互操作规则。切换、重载和关服随共享生命周期关闭 Context。

正文默认按普通脚本处理，可用 `function interact(event) { ... }`，也可用顶层 `const interact = event => { ... }`。顶层作用域通过 Polyglot bindings 获取函数。`print`/`console` 输出进入页签控制台。

需要 ES 模块时，将 `// @module` 作为首个非空白行，事件用 `export function interact(event) { ... }` 导出。支持 `import/export` 和顶层 `await`；相对导入以执行端游戏实例根目录中的虚拟 `Script.mjs` 为基准。关联正文按 CNPC 原逻辑拼接，模块文件单独保存在执行端。示例见 `测试脚本/正常脚本/ES2024/08_模块导入导出与顶层等待.es2024.js` 和 `模块数据.mjs`。

`async/await`、Promise 不会自动创建后台线程或浏览器/Node 事件循环。CNPC 事件仍从服务端主线程进入；跨 tick 调度使用 CNPCplus `Scheduler`。异步函数返回不会让 CNPC 等待任意外部任务完成；事件取消、伤害改写等应在事件同步阶段完成。未处理的 Promise 拒绝使用 GraalJS 的 `throw` 策略报告。

简单检查只调用 `Context.parse`，与运行使用相同的标准版本和脚本/模块选择；不注入 globals、不执行解析结果、导入模块或事件。只报告语法错误与位置，不能保证发现动态 CNPCplus/Java 成员、参数数量或不存在的模块文件。普通 ES5 保持原有检查路径。

本轮已在独立服务端验证 ES2024 真正执行、API 写入、页签语言保存/重载、简单自检、补全和错误定位。完整覆盖及尚未逐项交互执行的示例见根目录 `验证报告.md`。
