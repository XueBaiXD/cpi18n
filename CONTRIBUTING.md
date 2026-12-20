# 参与 cpi18n

原作者：SmallGodGold(Xiaol789zxc) · 维护者：XueBaiXD。请保留[原有版权与 MIT 许可](LICENSE)、源码署名和[第三方声明](src/main/resources/META-INF/cpi18n/THIRD-PARTY.txt)。修改者可单独署名，不替换原作者。

## 报告问题或提交译文

- 先搜索已有 Issue。报告 Bug 时使用[中文表单](.github/ISSUE_TEMPLATE/bug_report.yml)，写明版本、最短复现步骤、预期和实际结果。偏好丢失请区分重连、`/cpi18n reload` 与停服重启。
- 译文问题请给出虚构的原文、目标语言、显示位置和预期译文。仅本服使用的术语可写入增量词典，不必修改内置词库。参见[配置与术语指南](docs/configuration.md)。
- Issue、PR、提交历史和 CI 日志均可能公开。只提供脱敏片段；检查截图、路径和异常信息，移除玩家名、UUID、IP、私聊、数据库连接信息、API 密钥和令牌。不要提交实际数据目录、缓存、备份或完整日志。
- 安全漏洞请私下联系维护者，不要公开利用细节。凭据如已暴露，先撤销或轮换，不能只删除评论。

## 准备 PR

1. 从最新的 `main` 创建独立分支，一个 PR 解决一个问题。避免无关格式化、版本调整、IDE 文件、依赖 JAR 和 `target/` 产物。
2. 使用 UTF-8 无 BOM；Java 代码及 API 兼容 Java 8。原类保留原包名，新增业务类放在 `net.bai.cpi18n` 下，插件入口仍是 `cn.comicalpixel.cpi18n.Cpi18n`。PacketEvents 和 PlaceholderAPI 都是可选依赖，缺少其中之一时不应影响基础语言选择。
3. 配置变更要说明新服默认值、旧配置行为及回退方法。1.5.3 新服默认 `storage.type: file`，旧服显式选择的 `memory`、`mysql` 仍须支持。词典变更请保留变量、颜色代码和交互含义，区分全局译法与场景特例。
4. 用虚构数据补充最小回归用例，同步相关说明。按 [PR 模板](.github/pull_request_template.md) 写明已验证内容、未验证项与原因。只改文档时可说明检查过的链接、示例和对应配置键。

## 构建与检查边界

[工作流](.github/workflows/build.yml) 在面向 `main` 的 PR、`main` 推送和手动触发时执行。PR 使用只读仓库权限，不需要提供密钥，不上传构建产物。不要用特权事件执行 PR 代码，也不要在带有生产凭据的机器上运行未经审查的构建或脚本。

| 步骤 | 前提与范围 |
|---|---|
| 打包 | 在项目根目录使用 JDK 21 和 Maven 3.9，执行 `mvn -B -ntp -U package`。编译目标为 Java 8；成品是 `target/cpi18n-<pom 中的版本>.jar`，不是 `original-*`。 |
| 隔离源码用例 | PowerShell、JDK 8 和 21 都须可用。先让 Maven 将所需 API 和传递依赖解析到 `$HOME/.m2/repository`。给 `build-tools/tests/verify-translation.ps1` 显式传入 `-Jdk8`、`-Jdk21` 两个 JDK 根目录。脚本编译选定源码和测试替身，不使用成品 JAR。 |
| 静态验收 | 还需本地 Maven 仓库中的 ASM 和 ASM Tree 9.7.1，解析命令见工作流。调用 `build-tools/verify-release.ps1` **必须带 `-ArchiveOnly`**，用 `-Jar` 指定本次确切成品，`-Java8Home`、`-Java21Home` 指向对应 JDK。核对文件名、版本、资源、字节码和 SHA-256。 |

**不要省略 `-ArchiveOnly`。** 完整验收包含加载成品和执行插件启停的探针；`verify-nms.sh`、`papi_regression.py` 和 `gui_compat.py --jar` 也会使用成品类，不能替代静态检查。缺依赖或验收器与版本、默认配置不一致时应报告失败，不改名冒充旧包、不跳过断言。无需启动插件、游戏客户端或服务端；CI 通过不代表已完成真服测试。
