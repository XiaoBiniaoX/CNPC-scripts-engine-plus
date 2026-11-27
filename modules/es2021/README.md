# ES2021 模块模式

引擎选择 `ES2021 (GraalJS)`。普通页无需模块标记，事件用顶层 function；使用 import/export 时，首个非空白行精确写 `// @module`，之前不能有其他说明注释。

当前通过前置 ScriptHostApi 1.1 注册，稳定 ID `cnpcscripting:es2021.js`。宿主每页每 generation 只 load 一次，load 没有 event；invoke 使用当前绑定，嵌套调用后恢复外层。旧 scope 失效后解释器由宿主释放。生产回归需包含新版公开 API 的前置 JAR，旧生产验证仅保留为历史。

```javascript
// @module
import { label } from './模块数据.mjs';

export function interact(event) {
    event.npc.say(label);
}
```

配套 UTF-8 文件 `模块数据.mjs`：

```javascript
export const label = 'ES2021 模块就绪';
```

将主文件粘贴到一个 NPC 数字页。辅助文件不粘贴到页签，应放在执行端游戏实例工作目录，即含 `mods`/`config` 的目录；专服在服务器部署。主页面相对路径从该目录解析，辅助模块内部的相对路径从辅助模块所在目录继续解析。

页签通过单个内存虚拟文件 `./.cnpcscripting-page.mjs` 加载，取得模块 namespace；不需要在磁盘创建该文件。真实导入委托默认文件系统，读取模块源码时先应用同一 ES2021 解析约束。无自动 npm 下载、Node.js 模块解析或 require。

事件按 namespace 上的同名可执行成员查找，必须导出；`export default` 不自动成为 interact。每页 Context 有自己的模块缓存，重载/切换语言后重新加载。缺失 hook 缓存、异常停页、输出及 scope 由前置统一管理；附属只编译/调用/释放本语言资源。错误位置只有属于不可变 SourceBundle 时才映射到正文或关联源，磁盘模块不能伪装成主正文。

本版拒绝 ES2022 类字段、私有字段、静态块和**顶层 await / for await**。async 函数内部的 await/for-await 可用，但不能用异步完成后才改伤害或取消已返回的事件。Promise 不是 tick 调度器；延迟使用 Scheduler。

“简单检查”只解析当前正文，不执行模块、不递归读取依赖，不保证发现缺文件、错误导出名或导入文件里的语法错；实际加载会验证被读取的模块。本实现直接使用已内嵌 GraalJS21.2 Parser，因为该版本的 Context.parse 对模块正文存在延迟解析行为，且 top-level-await 选项不足以执行版本上限。

配套测试：`测试脚本/正常脚本/ES2021/08_模块导入导出.es2021.js` 和 `模块数据.mjs`。验证驱动额外覆盖未闭合模块、类字段、顶层 await/for-await、外部模块同类拒绝、合法嵌套 async 与检查不执行顶层代码。
