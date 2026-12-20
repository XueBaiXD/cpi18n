# cpi18n 1.5.4：离线最终包验收

以下命令默认只做交付 JAR 的静态检查（`-ArchiveOnly`）。该模式在 Java 8 和 21 上读取压缩条目、字节码和 YAML，插件 JAR 仅作为数据文件打开。按项目规则，没有额外授权时不能省略该开关。

静态检查包含仓库地址、原作者、维护者与随包的第三方声明和许可文件。只接受**明确指定**的 `cpi18n-1.5.4.jar`，不自动挑最新文件、不调用 Maven、不读取项目的源码、映射、`target/classes` 或其他构建中间产物。`.m2` 必须事先就绪；缺少依赖直接失败，不会联网补齐。不会下载或启动服务端，不会修改传入的 jar。

项目根目录 PowerShell 命令（换成实际成品；可在其他目录存放）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\build-tools\verify-release.ps1 `
  -ArchiveOnly -Jar '.\target\cpi18n-1.5.4.jar'
```

`-ExecutionPolicy Bypass` 仅用于该子进程，不设置持久策略。也可传 `-Java8Home`、`-Java21Home`、`-Repository`；运行器默认使用本机 Zulu 8u492、Oracle JDK 21 和 `$HOME/.m2/repository`，并核对实际 JVM 主版本。只由 JDK 21 的 `javac --release 8` 编译**测试器**，绝不编译插件。静态检查成功时退出码为 0，最后一行是 `PASS archive only: cpi18n 1.5.4 (SHA-256)`。

静态模式只运行第一行的 `archive`。经授权执行完整检查时，每个 JDK 启动四个互不共享类加载状态的 `-Xverify:all` 进程：

| 模式 | 正向断言与负向对照 |
|---|---|
| `archive` | 输入 jar 不在应用 CP 上。检查条目/CRC/类头、业务 major 52、库可用于 Java 8，拒绝重复条目、内嵌 jar、意外类包、原始 Gson、Multi-Release、外挂 manifest Class-Path。检查 UTF-8、十三份 YAML（包含 1516 条基础词条与 6 份可选模块中的 629 条词条）、旧 Bukkit 描述符、入口、版本、命令/别名/softdepend 和 JDBC service。 |
| `core` | 仅有 Spigot 1.8.8 API、所需基础依赖、ASM 和指定 jar。先确认没有 PAPI、PacketEvents、Adventure、ProtocolLib、原始 Gson；对实际依赖 PAPI/PE 的两个类强制解析并要求出现对应缺类错误。随后对所有非隔离业务类逐个解析声明的字段、构造器、方法、泛型等，逐类核对代码确实来自输入 jar。只排除四个隔离实现及元数据证明属于它们的内部类，不按包名整批跳过。 |
| `full` | 单独加本地实际 PAPI 2.11.6、PacketEvents API 2.14.0 和 Adventure 4.17.0 及其基础类型。解析**全部**业务类；基于该 JVM 的类资源检查字节码成员引用、继承、类型描述符、静态/实例调用、构造器、`invokedynamic`/handles。验证 PAPI 的延迟注册目标与构造器、注册/注销 API 调用、事件回调、扩展标识与空/未知输入的返回值，以及收/发包监听方法是否确实覆写。`core` 和 `full` 都执行真实的私有 Gson 业务路径、JDBC `ServiceLoader` 唯一提供者与 URL 正/负识别，不连接数据库。 |
| `bind-core` | 不加可选依赖，输入 jar **不在父加载器 CP** 上；用真实 `PluginDescriptionFile`、`PluginClassLoader`、`PluginCommandYamlParser` 与轻量 Bukkit 接口代理，在私有临时数据目录执行插件 enable/disable。配置仅用内存存储和离线词典，无在线玩家，不执行调度任务。核实 `/lang`（含 `/language`）及 `/cpi18n` 的实际 executor/completer、不同命令的分发与语言补全，以及注册监听器的运行时注解；只看 YAML 不算命令已绑定。 |

脚本的依赖白名单与编译参数见 [verify-release.ps1](../verify-release.ps1)。不加载整个 Maven 编译 CP 或任何不相关插件；每次仅在随机临时目录写入测试器、夹具配置与数据并清理。开始与成功结束时核对输入 SHA-256。测试进程拒绝 socket 连接/监听、外部进程及夹具以外的文件写入；Java 21 的 `System.setSecurityManager` 弃用提示是预期的，这不是供运行不受信任代码用的安全沙箱。

**范围**：API/JVM 和成品检验，不证明真实服务器中的 NMS 映射、网络包行为、真实 PAPI/PacketEvents 启停顺序，也不验证 MySQL 权限或连通性。实机测试由服主完成。
