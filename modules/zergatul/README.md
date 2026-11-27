# Zergatul 内嵌依赖（NeoForge 1.21.1）

上游：<https://github.com/Zergatul/java-scripting-language>，固定提交 `1a29d05b2006916d5865d1f20239df2a3e3c52b9`，MIT 许可证。不可变源码 ZIP SHA256：`ac590e144a24907ef4c296255134630aff62e04947ed70341db75cbb04802b00`。

`prepare-dependency.py` 下载该归档和所需 Maven 依赖，校验后生成本项目 `libs/engines/top/cnpcscripting/embedded/zergatul/0.0.0-1a29d05b-java17-3/` 的二进制、源码及 POM。普通离线构建直接使用这些已准备的文件，无须再次联网。准备过程使用 JDK21 以 `--release 17` 编译上游 545 份源码，不执行上游测试或任何用户脚本。

回移改动：

- Java 21 List 的 getFirst/getLast/addFirst/reversed 改为等价 Java 17 操作；TypeDisplayFormatter 模式 switch 改为 instanceof；Binder 中 Java 17 不接受的冗余类型模式改为一次求值和 null 判断。
- javac 使用 `--release 17`，上游动态脚本字节码版本从 V21 改为 V17。
- `com.zergatul.scripting` 重定位为 `top.cnpcscripting.internal.zergatul`，包括字节码中的内部名。
- 动态类加载器以 `JavaInteropPolicy.getClassLoader()` 所提供的根绑定/NeoForge 加载器为父加载器，兼容每页全局字段及其他模组类型。
- 添加稳定模块名的 Manifest，使 NeoForge JarJar 能识别；Binder 中两处 privateLookupIn 前按实际目标类型添加模块 reads，保留原有包 opens 与 final 限制。

MIT 许可证保存在二进制与源码 JAR 的 `META-INF/LICENSE-zergatul`。ASM 由 NeoForge 提供；JSpecify 只参与编译注解。LuaJ 依赖同脚本下载，采用 Maven Central 公开 SHA1 校验并记录 SHA256。

脚本通过 `Java<完整类名>` 引用 Java 类型，嵌套类使用 `$`；`对象.#字段`、`对象.#方法()` 使用上游 MethodHandles/VarHandle 机制。不配置沙箱、类型白名单或方法过滤。JVM 模块开放规则、final 字段限制及实际游戏映射仍适用。

检查路径只调用 Analyzer（词法、语法和绑定），不生成/执行脚本字节码或初始化用户类。运行路径按页签生成独立静态根字段，注入 CNPC 全部 globals，再编译脚本，执行顶层代码并按原事件名调用静态函数。
