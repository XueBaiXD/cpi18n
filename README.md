# cpi18n

玩家语言选择与可选的数据包翻译。使用 Bukkit 接口与按能力探测的 NMS 反射，兼容目标为 Minecraft Java 版 1.8–26.x；不把所有服务端分支或未来小版本视为已验证。

[安装](#安装) · [命令与权限](#命令与权限) · [PlaceholderAPI](#placeholderapi) · [配置](#配置) · [兼容性说明](#兼容性说明) · [配置与术语指南](docs/configuration.md) · [贡献指南](CONTRIBUTING.md) · [更新记录](UPDATELOG.md) · [MIT 许可证](LICENSE)

## 元信息

| 原作者 | 维护 |
| --- | --- |
| [<img src="https://avatars.githubusercontent.com/u/133474289?s=96" width="48" alt="comicalpixel">](https://github.com/comicalpixel) | [<img src="https://avatars.githubusercontent.com/u/279242511?s=96" width="48" alt="XueBaiXD">](https://github.com/XueBaiXD) |
| [SmallGodGold(Xiaol789zxc)](https://github.com/comicalpixel) | [XueBaiXD](https://github.com/XueBaiXD) |

- 版本：1.5.4
- 字节码：Java 8；运行时 JDK 由你的服务端决定，不是所有 MC 版本都能用 Java 8 启动。
- 可选依赖：PacketEvents（按 2.14.0 API 编译，仅发包翻译与相关保护需要）；PlaceholderAPI（按 2.11.6 API 编译，仅占位符需要）。两个插件彼此独立。
- 不依赖 ProtocolLib。cpi18n 运行时不下载任何依赖，也不读取、覆盖或清理旧版留下的依赖 jar。
- 玩家语言存储：新服默认 `storage.type: file`，手选记录保存在 `plugins/cpi18n/player-locales/<UUID>.txt`，重启仍保留。已有配置中的 `memory`、`mysql` 继续生效。内存模式重连或执行 `/cpi18n reload` 不丢偏好，但卸载插件或停服后丢失；多服共享可用 MySQL。切换类型不会迁移旧记录，自动识别结果不持久化。

## 开源与下载

自 1.5.2 起，cpi18n 以 [MIT 许可证](LICENSE) 开源：[GitHub 仓库](https://github.com/XueBaiXD/cpi18n) · [1.5.4 成品与校验值](https://github.com/XueBaiXD/cpi18n/releases/tag/v1.5.4) · [对应版本源码 ZIP](https://github.com/XueBaiXD/cpi18n/archive/refs/tags/v1.5.4.zip)。服主请下载 JAR；从源码构建请解压 ZIP，按下方[构建与检查](#构建与检查)操作。

使用或分发本项目代码时，请保留 SmallGodGold、XueBaiXD 的版权声明和 MIT 许可文本。第三方组件沿用各自的许可。Gson、OpenCC 词典数据和 MySQL Connector/J 的来源及许可见[第三方说明](src/main/resources/META-INF/cpi18n/THIRD-PARTY.txt)；JAR 内的 `META-INF/cpi18n/LICENSE` 是插件的 MIT 许可，根目录的 `LICENSE` 是 MySQL Connector/J 的许可文件。

## 功能

- `/lang`、`/language` 打开语言选择界面
- `/lang <language>` 直接切换自己的语言，`/lang reset` 恢复自动识别
- `/cpi18n` 显示管理帮助，不打开 GUI
- 管理命令包括 `help`、`info`、`set`、`reload`、`terms`、`test`、`trace`、`stats`、`validate` 等
- 支持语言包、离线词典、可选远程翻译和玩家语言持久化

## 安装

1. 停服并备份原插件。将旧 cpi18n 移出 `plugins/`，再放入 `cpi18n-1.5.4.jar`。保留原有的 `plugins/cpi18n/` 数据目录。
2. 只需要帮助、语言选择或语言设置时，无需安装其他插件。需要翻译其他插件的数据包时，手动安装与服务器相容的 [PacketEvents](https://github.com/retrooper/packetevents/releases) Bukkit/Spigot 插件；需要变量时，手动安装 [PlaceholderAPI](https://github.com/PlaceholderAPI/PlaceholderAPI/releases)。开发期 Maven 依赖不等于可部署的服务端插件。
3. 正常启动即可；不会在服务器根目录生成依赖缓存，不再需要“先下载、再重启”两次启动。仅在 cpi18n 自己的数据目录中生成或读取配置、语言、词典等文件。
4. 旧版本可能已在 `plugins/` 放过 PacketEvents，升级不会帮你删除或覆盖它。若有同名插件多份，请先确认其他插件是否使用，再由服主手动处理。

## 命令与权限

| 命令 | 说明 | 权限 |
|---|---|---|
| `/lang`、`/language` | 打开语言选择界面 | `cpi18n.use`（默认 true） |
| `/lang <language>` | 设置自己的语言 | `cpi18n.use` |
| `/lang reset` | 删除手选记录并重新识别客户端语言，识别失败用默认语言；不解除管理员锁定 | `cpi18n.use` |
| `/cpi18n`、`/cpi18n help [页码]` | 按当前身份和权限分页，每页最多 7 条，默认显示第 1 页 | 无 |
| `/cpi18n info` | 查看服务器默认语言等信息 | `cpi18n.info`（默认 op） |
| `/cpi18n info <player/uuid>` | 在线显示当前生效语言；离线查询当前存储中的手选偏好，另列管理员锁定。无记录与读取失败分别提示，不用默认语言代替 | `cpi18n.info` |
| `/cpi18n set <player> <language>` | 设置玩家语言 | `cpi18n.set`（默认 op） |
| `/cpi18n reload` | 重载配置、语言和翻译服务 | `cpi18n.reload`（默认 op） |
| `/cpi18n version` | 查看版本、运行状态和服务端信息 | 无 |
| `/cpi18n test <语言> [--context=场景] <文本>` | 本地预览，不提交请求或写缓存 | `cpi18n.test` |
| `/cpi18n trace <语言> [--context=场景] <文本>` | 另显示来源、跳过原因、缓存与远程需求 | `cpi18n.trace` |
| `/cpi18n admin` | 玩家打开只读管理面板；按已有权限显示、分页并再次核对各入口权限 | `cpi18n.admin` + 对应查看权限 |
| `/cpi18n terms check <词条>`、`search <关键词> [页码]` | 精确查询、跨词典和场景搜索；数字结尾的多词搜索可追加 `--page=1` | `cpi18n.terms` |
| `/cpi18n terms conflicts [页码]`、`validate [页码]` | 词条覆盖、反向歧义，以及格式、重复键、场景和变量检查 | `cpi18n.terms` |
| `/cpi18n doctor` | 离线诊断依赖、配置、翻译状态；玩家执行时额外检查 NMS 能力 | `cpi18n.doctor` |
| `/cpi18n benchmark [次数]` | 异步测量本地样例预览，默认 64 次，最多 256 次，预算 250 ms；不测网络或游戏帧率 | `cpi18n.benchmark` |
| `/cpi18n stats` | 各场景首次查询的完整、部分、回退计数与命中率，以及队列、请求延迟和退避统计 | `cpi18n.stats` |
| `/cpi18n missing list [页]`、`/cpi18n missing top` | 按频次分页或查看前 10 条缺译界面文本 | `cpi18n.missing` |
| `/cpi18n missing ignore <ID>`、`/cpi18n missing clear` | 忽略一条，或清空已启用的缺译与预热统计（保留忽略记录） | `cpi18n.missing` + `cpi18n.missing.edit` |
| `/cpi18n missing add <ID> <简体中文译文>` | 将无变量的英文界面原文加入全局增量词典，不覆盖已有增量词条 | 上述两项 + `cpi18n.terms` + `cpi18n.terms.edit` |
| `/cpi18n validate` | 检查生效配置、语言包、词典及缓存状态 | `cpi18n.validate` |
| `/cpi18n terms` | 查看合并后的术语数量 | `cpi18n.terms` |
| `/cpi18n terms list [页]`、`/cpi18n terms find <关键词> [页]` | 分页浏览或搜索增量词条，每页 7 条 | `cpi18n.terms` |
| `/cpi18n terms add <原文> => <译文>`、`/cpi18n terms remove <原文>` | 添加、覆盖或移除增量词条 | `cpi18n.terms` + `cpi18n.terms.edit` |
| `/cpi18n terms export` | 仅导出自定义增量词条到 `exports/terms-custom-*.yml`，拒绝敏感内容，不覆盖已有文件 | `cpi18n.terms` + `cpi18n.terms.export` |
| `/cpi18n terms reload` | 从磁盘重读词典，不重载玩家存储 | `cpi18n.terms` + `cpi18n.terms.edit` |
| `/cpi18n cache remove <语言> <原文>` | 删除该语言的匹配缓存，同一模板的不同数值会一起失效 | `cpi18n.cache` + `cpi18n.cache.clear` |

管理权限默认 `op`，`cpi18n.use` 默认 `true`。其他管理权限与子命令对应：`cpi18n.languages`、`cpi18n.dependency`、`cpi18n.cache`、`cpi18n.validate`、`cpi18n.lock`、`cpi18n.terms`、`cpi18n.protect`、`cpi18n.debug`。修改锁定、术语或保护词分别额外需要对应的 `.edit`；清缓存额外需要 `cpi18n.cache.clear`。

添加术语时，原文和译文各为一个词可用 `/cpi18n terms add sky 天空`。任一侧含空格时，用两侧带空格的 `=>` 分隔，例如 `/cpi18n terms add blue sky => 蓝天`。启用词典时，命令保存成功后立即生效，并分批刷新在线玩家的物品和计分板；不用清空缓存。手动编辑词典后使用 `/cpi18n terms reload`，更改 `config.yml` 后使用 `/cpi18n reload`。删除增量覆盖会恢复下层词条。`test`、`trace` 只测试文本翻译，不模拟具体数据包的长度、颜色分栏或短译规则。不要在命令里粘贴密码或密钥，服务端可能有命令记录。

例如，诊断一个未命中的矿区名：

```text
/cpi18n trace zh_cn Crystal Mine
/cpi18n terms add Crystal Mine => 水晶矿区
/cpi18n test zh_cn Crystal Mine
/cpi18n terms find Mine
```

## PlaceholderAPI

不需要 eCloud 扩展或额外下载。在已安装并正常启用 PAPI 的服务器，用**在线玩家身份**测试：

```text
/papi parse me %cpi18n_language_code%
/papi parse me %cpi18n_locale%
/papi parse me %cpi18n_language_name%
```

前两项返回同一个语言代码，例如 `zh_cn`，第三项返回对应语言包的 `display-name`。没有在线玩家上下文时返回空串，不以默认语言冒充离线玩家的已存设置。从控制台测试请把 `me` 换成在线玩家名。若原样显示 `%cpi18n_...%`，先执行 `/cpi18n dependency` 区分“PAPI 已启用”与“cpi18n 扩展已注册”，再看是否有注册被拒绝或同名标识符冲突；不会强行替换其他扩展。

## 配置

首次启动自动生成 `config.yml`、语言包和词典。常用配置包括 `default-locale`、`languages`、`storage.type`、`translation.enabled`、`translation.provider` 与 `packets.enabled`。

语言包的 `description` 支持 YAML 多行文本，推荐使用 `|-`：

```yaml
description: |-
  适用于大厅和菜单。
  支持 SkyWars、BedWars 等玩法。
  可以继续添加更多说明。
```

### 语言菜单和消息

`config.yml` 的 `languages` 同时控制启用的语言和菜单中的排列顺序。默认三行菜单的第二行从左至右依次显示 English、简体中文、繁體中文。每行最多七项，末行未排满时居中。多页菜单在底部两端显示翻页箭头，切换语言后保持当前页。

每种语言的显示名称、图标和介绍取自对应的 `lang/<语言>.yml`。介绍按行显示。菜单标题、选中标记、语言代码行和翻页文案位于 `messages.gui`。将 `code` 设为 `""` 可隐藏语言代码。管理帮助和命令反馈位于 `messages.command`。玩家看到自己的语言，控制台使用 `default-locale`。完整样例见 [简体中文语言包](src/main/resources/lang/zh_cn.yml)。

在 `config.yml` 设置统一前缀：

```yaml
messages:
  prefix: "&3[&bcpi18n&3] &f"
```

在语言包调整正文，保留所需的变量：

```yaml
messages:
  gui:
    selected: "&a✓ 正在使用"
  command:
    set: "%prefix%&a语言已切换为 &f%name%&a。"
```

升级时，未修改的 1.3.9、1.3.10、1.4.0 等旧版及 1.5.2 内置语言包及旧默认前缀会在内存中使用新配色，不重写原文件。改过的语言包保留原有配色；要采用新样式，可比照 JAR 中的 `lang/` 合并。旧语言包中的自定义文案优先，缺少的键会从对应的内置语言包补齐。沿用旧版的 `command.set` 等点号写法也可以。修改后执行 `/cpi18n reload`。

### 实时翻译和玩家名

`translation.enabled: false` 只保留语言包本地化，不读取旧译文来改写消息；`packets.enabled: false` 才是关闭所有发包处理。语言菜单、命令以及管理员自定义语言文本仍然可用。

- `translation.provider: hybrid` 时，系统聊天默认使用 `translation.remote.chat-delivery: immediate`。本地词典或缓存命中时立即显示译文；首次遇到未知句子，可能只显示部分译文或原文，同时在后台请求翻译。不会把同一条聊天再发一次。相同模板后续可使用缓存。旧配置未设置此项也按 `immediate` 处理。
- 如果希望首条消息也等远程结果，把 `chat-delivery` 改成 `ordered`。只在此模式下使用同级的 `chat-wait-ms`（默认 250，范围 0–2000，按服务端 tick 检查）。超时按本地结果发送。`timeout-ms` 控制后台请求；要完全关闭远程翻译，改用 `translation.provider: dictionary`。
- 玩家聊天保护根据整条可见消息判断。玩家说过 `Shop`，不会仅凭公告的某个 JSON 节点也是 `Shop` 而跳过整条公告。玩家姓名和原话都匹配的聊天回显、整句原话以及命令回显保持原样；插件自产的已本地化消息按接收者隔离。脱去斜线的单词命令回显只保护发送者。支持昵称和常见私聊、公会、队伍聊天格式；自定义格式可在 `translation.protected-chat-prefixes` 填写前缀列表，例如 `["[帮派聊天]", "[私聊频道]"]`，按整行开头匹配，忽略颜色与大小写。
- 聊天和 HUD 使用独立于批量物品的线程池。玩家请求命中尚未执行的低优先级预热时提升其优先级，仍共享一次查询。关闭菜单时只放弃没有其他等待者、尚未执行的该窗口任务；已经发出的请求不会强制中断。同一队列中优先处理聊天或窗口标题，同级先进先出，预热排最后。`translation.remote.max-queue-ms` 默认 5000，入队时定期清理超时任务，执行前再核对一次。`translation.overlay-expiration` 的 `title-ms`、`subtitle-ms` 默认 2000，`actionbar-ms` 默认 1200。过期、语言改变、后续新提示或未获得新译文时不再补发 HUD；设为 0 仅禁用对应补发。
- `translation.remote.apply-to` 控制预热范围，空列表不发起预热；计分板默认仅查本地词典与缓存，需显式添加 `scoreboard` 才会请求远程。形似玩家账号的计分板行标识不改名。
- 先识别在线账号和最近离线的账号，再结合加入、离开、击杀、玩家名字段等上下文判断。识别到的 ID、UUID、网址、占位符等会在查词典和远程请求前替换成标记，显示时逐条还原。例如 `Diamond joined the game` 中 `Diamond` 保持原样，未识别为账号的物品名 `Diamond` 则可译为“钻石”。未见过的纯字母账号与普通单词重名且缺少上下文时无法可靠区分，可在 `translation.protected-words` 中补充，重载后生效。

- `translation.recent-player-seconds` 控制离线名字保留时长（默认 600 秒，最多记录 1024 个，设为 0 不保留）。例如在线玩家名叫 `Diamond`，`You killed Diamond` 仍显示账号，而 `Diamond Sword`、`Purchase Diamond` 按物品语境翻译。显示菜单标题和计分板标题时可使用确定的本地词条；不会重命名计分板上的真实玩家。
- `packets.items.multiline-lore` 默认开启。连续、同样式的叙述句可合并为一次查询，再按原宽估算换行；`packets.items.lore-width` 默认为 0（自动），也可设 1–160 列，汉字约占两列。属性、数值、特殊分隔和交互组件不跨行重排。长句无法安全重排时逐行仅查词典和已有缓存，不产生第二轮网络请求。关闭后逐行处理；两种模式均保留装饰、占位符和进度等动态片段，例如 `Durability: 128/500` 只译标签。
- `packets.items.refresh-after-translation` 默认开启。容器仍打开、能确认窗口 ID 且光标为空时，合并同一玩家的成功回调，在译文就绪后等待 1–2 tick 合并刷新。窗口关闭、换页或物品已被替换时丢弃旧回调，不重发旧快照。此等待不包括远程服务耗时。纯发包虚拟菜单或特殊容器若不兼容可关闭；不匹配的窗口、装备和普通背包留待下一次发包。
- `translation.remote.max-requests-per-minute` 默认每分钟最多启动 120 个远程翻译任务，兼容参数重试仍算同一任务。失败按模板退避，连续网络错误、限流或鉴权失败时暂停请求，期间使用本地结果。`translation.remote.prewarm` 只接受服主指定的固定短句，启动或重载后从前 256 条中按语言分批处理。不要把玩家数据填入此列表。
- 默认 `hybrid` 会把需要远程翻译的文本交给配置的服务。插件尝试跳过聊天、敏感命令与凭据，遮盖账号、占位符、数值和术语；无法保证识别任意插件的私有消息格式。完全禁止外发请用 `translation.provider: dictionary`。

### 动态句式与场景词库

自定义文件不会自动追加新选项。监狱服建议在已有的 `translation` 下设置 `server-profile: prison`，然后执行 `/cpi18n reload`。不要重复创建顶级节点：

```yaml
translation:
  server-profile: prison
  dictionary:
    modules: []  # 可在预设之后手动追加词库
```

| `translation.server-profile` | 先行加载的模块（依次） |
|---|---|
| `general`（默认）、`custom` | 无，仅读取手选列表 |
| `prison` | `economy`、`enchantments`、`prison` |
| `bedwars` / `skywars` | `pvp` 加对应玩法模块 |
| `survival` | `economy`、`enchantments` |

`translation.dictionary.modules` 默认 `[]`，手选列表在预设之后加载；重复模块以最后一次的位置为准。监狱模块包含 347 条词条。旧文件恰好包含 1.5.0 的 47 个键时，只在内存补齐 300 个新键；保留旧键上的自定义译文。删减过或另加键的文件需手动合并 [prison.yml](src/main/resources/dictionary/modules/prison.yml)。只释放启用的模块到 `dictionary/modules/`，停用不会删除文件。命中同名键时后面的模块优先。损坏的模块会跳过并记录警告。

查看 [完整配置](src/main/resources/config.yml) 中的 `translation.templates`。例如 `You mined 1,024 blocks` 直接得到 `你挖掘了1,024个方块`，更换数量无需再请求。支持无变量固定句、`{0}` 到 `{9}` 以及 `{amount}`、`{player}` 等命名变量。变量只绑定已保护的值，或明确矿区与等级位置的 A–Z 单字母，不匹配任意一段文字。每种语言内同一变量只出现一次，各语言变量集合一致。支持调整语序；带点击或颜色的不同 JSON 节点只有在不移动交互和变量时才套用整句，否则按节点翻译。自定义列表会替换默认列表，设为 `[]` 可禁用。

未修改的 1.4.0 九条和 1.5.0 的 64 条默认模板会在内存中升级到 170 条，不改写磁盘。自己改过模板列表的服主可从新版配置挑选需要的句式并入原列表。内置示例：`Your private mine will reset in 30 seconds.` → `你的私人矿区将在30秒后重置.`，`You received 3x Diamond Pickaxe` → `你收到了3把钻石镐`。英文单复数、常见时间单位缩写和数量写法可共用模板；保留原有句尾标点。

### 同一个词在不同场景使用不同译文

把下列配置并入已有的 `translation`，执行 `/cpi18n reload`，再用 `/cpi18n trace zh_cn --context=scoreboard Rank: 12` 检查。计分板应显示“矿阶: 12”，物品说明里的 `Rank` 则译为“所需等级”。

```yaml
translation:
  context-terms:
    scoreboard:
      zh_cn:
        Rank: {text: "矿阶", match: phrase, priority: 10}
    inventory:
      zh_cn:
        Rank: "品质"
    item-lore:
      zh_cn:
        Rank: "所需等级"
    chat:
      zh_cn:
        The Pit: {translate: false}
        Party Invite: {text: "组队邀请", match: exact}
```

支持 `chat`、`actionbar`、`title`、`subtitle`、`scoreboard`、`entity`、`tab`、`bossbar`，以及 `inventory` 和它的三个子场景 `window`（窗口标题）、`item-name`、`item-lore`。子场景优先于 `inventory`，再回落到全局术语。规则只作用于指定目标语言；省略语言层直接填字符串时只作用于 `zh_cn`。`phrase` 按单词边界匹配，`exact` 匹配整段；同场景内先比 `priority`（默认 0），再取较长匹配。`translate: false` 保护命中部分。账号、命令、链接和占位符仍然优先保护。计分板的手动 `short-terms` 仍在普通翻译前生效。

远程请求只增加固定的玩法与显示位置说明，不附加玩家身份、上下文聊天或周围物品。普通请求和缓存按预设、场景、语言及脱敏模板隔离，同一标签不必在菜单、计分板和聊天中共用远程结果。旧无场景缓存不会误用于带场景请求。仅服主明确写入 `translation.remote.prewarm` 的固定短句使用全局预热结果，因此不要在此列表写入依赖场景的歧义词。预热最多占用每分钟预算的前四分之一（低限额单独保留前台额度）。

### 缺译收集与高频预热（默认均关闭）

- 设 `translation.missing.enabled: true` 后，插件只从窗口、物品和计分板中筛选适合记录的脱敏短句。不记录聊天、指令或 HUD；过长、疑似敏感或含技术标识的内容会跳过，并非所有漏译都会收集。后台查询尚未完成时不列为新缺译；确认失败后才计入，取消和过期不计失败，命中缓存、成功翻译或补词后复核并移出缺译榜，独立保留热度。默认最多 500 条、保留 14 天，可用 `max-entries`、`retention-days` 调整。
- `/cpi18n missing top` 查看高频缺译。若 `#12` 是无变量英文 `Mystery Area`，可执行 `/cpi18n missing add 12 神秘区域`。`{#0}` 等动态值需写入 `translation.templates`，改用 `{0}` 或命名变量，不能作为固定术语添加。只适用于某个场景的词用 `context-terms`，不要加入全局词典。
- `translation.auto-prewarm.enabled: true` 单独启用高频界面统计。默认保留频次较高的 100 条，出现至少 5 次才成为预热候选（`max-entries`、`min-occurrences`）。启动、重载和运行期间每约 5 分钟按语言及启用场景复核，跳过已有本地结果。首轮交替处理手写短句与高频界面，每 tick 最多检查 4 项；每轮合计最多提交 64 项，且不超过每分钟请求预算的四分之一。限额低于 4 时不预热。不启用混合翻译就不会发起远程预热。
- 两项在本地共用 `plugins/cpi18n/untranslated.yml`，每 5 分钟及重载、停服时保存。两项全部关闭时不读写该文件，不自动删除旧数据。筛选不能保证识别所有第三方自定义文本，涉及私密信息的界面请保持关闭。
- `/cpi18n stats` 的本地均值统计非阻塞文本处理，排队均值是后台任务入队至出队的等待时间，本地、排队和远程 P95 各取最近最多 256 次。即时完整率按可翻译的非阻塞文本查询中当次即得到完整译文的比例估算；受保护和跳过的内容不参与。部分译文和原文回退分开统计。以上均为当前翻译服务的统计，不是客户端端到端延迟。

### 计分板长度

`packets.scoreboard.layout` 可选：

- `balanced`（默认）：保留完整译文，先借位，再尝试精简冗余样式，仍放不下才缩短已知标签，最后回退原文。
- `full`：允许借位与安全精简样式，不做自动短译。希望尽量保留原有长标签的服主可以选此项。
- `compact`：优先用内置短标签；`original`：未超限使用译文，超限直接保留原文，不借位或精简样式。
- `packets.scoreboard.auto-short: false` 禁用全部自动短译（包括 `compact`）。手写的 `short-terms` 仍优先。短译不产生额外远程请求。

- 以服务端和客户端双方支持的格式为准。双方均为 1.13+ 时，显示名和队伍前后缀不再受旧版 32/16 字符限制。旧协议的行标识最多 40 字符，双方均为 1.18+ 时放宽；1.20.3+ 的独立显示组件不改计分项标识。
- 1.8 等旧协议的标题最多 32 个 UTF-16 单元，队伍前后缀各最多 16 个（颜色代码也占位置）。只有不显示成员名的行才允许前后缀借用空间，不跨越玩家名。放不下时保留原文，不截掉末尾或加省略号。旧版会尝试在剩余空间内补偿多空格对齐，保留原有进度条和数值。字宽按常见字体估算，无法保证自定义字体逐像素对齐。
- `packets.scoreboard.short-terms` 只作用于计分板。按完整标签或冒号前的文字匹配，保留后面的数值和格式，不改变物品、聊天等场景的译文。例如：

```yaml
packets:
  scoreboard:
    short-terms:
      zh_cn:
        "Blocks Mined": "挖掘"
        "Your Balance": "余额"
```

### 词典和缓存

`terms add` 的修改保存在主词典旁边的增量文件中，默认是 `dictionary/terms.custom.yml`。按内置基础词典 → 已启用的场景模块 → 磁盘主词典实际改动 → 增量词典的顺序合并，同名术语采用最后一层的译文。`terms` 统计合并后的词条，`terms list` 只列可移除的增量词条。1.3.5 的原始词典及已由旧版写回的布尔词条在读取时修复。

示例 `dictionary/terms.custom.yml`（手动编辑时保留 `entries` 分组）：

```yaml
entries:
  "Shop": "交易所"
  "Sky Block": {en: "Sky Block", zh_cn: "空岛", zh_tw: "空島"}
  "Pit 2": "天坑二区"
```

英文匹配忽略大小写和连续空格，同一起点的词条优先匹配最长短语。`en` 用作反向译文，`zh_tw` 省略时从简体转换。自定义词优先于旧整句缓存和自动识别的专有名词；实际玩家名、账号字段、命令、链接和占位符仍受保护。发往远程的句子使用标记代替已命中的术语，本地还原时采用对应译文。

1.5.4 内置 1516 条基础词条，另有 6 份可选模块共 629 条（部分键重叠）。主词典中识别为旧默认值的修订项，在加载时采用新译文，不回写磁盘。已有的不同译文和 `terms.custom.yml` 中的覆盖项仍然优先。

升级可以保留 `temp.yml`。**旧版没有校验指纹的译文不会直接命中**，首次遇到未覆盖的句子可能需要重新请求。新版按条记录保存时间和指纹，复核翻译源、模型、场景、文本与相关本地译法，减少旧译文遮盖新词条的问题。`storage.cache-days` 默认 30 天，0 表示不按时间过期。容量满时轮换最早写入的记录；聊天和离线词典的新结果只缓存在内存。旧文件中的原文按字面读取，包括句首、句末和连续的点。无法解析整个文件时，插件暂停写回并提示管理员。修复文件后执行 `/cpi18n reload` 可重新读取。

### 持续显示与语言切换

- `packets.tab`、`packets.bossbar`、`packets.entity-name` 默认开启。翻译 TAB 页眉与页脚、原生 BossBar 标题、受支持的实体自定义名称及已识别的 TextDisplay。默认只查本地结果；后台请求需在 `translation.remote.apply-to` 中分别加入 `tab`、`bossbar`、`entity-name`。旧版模拟 BossBar 的实体名走实体路径，不会改 TAB 的玩家条目。
- 只处理聊天组件中安全的 `show_text` 悬浮显示文字，不改点击命令、实体/物品载荷或签名玩家聊天。重连、实体销毁与 ID 复用时使旧刷新失效。切换语言按保留的原文分批刷新，不强行重开正在操作的窗口；无法确认安全时，标题或物品等到下一次原包发送。

## 构建与检查

PlaceholderAPI 2.11.6 编译依赖通过 Modrinth Maven 获取，CI 核对作者发布到 Hangar 的同版本文件 SHA-256。该依赖仅用于编译，不会随插件打包。

在工程根目录使用 JDK 21 和 Maven 3.9，执行 `mvn -B -U package`。依赖由 POM 解析，不需要 `libs/` 或本地服务端。输出为 `target/cpi18n-1.5.4.jar`；不要使用 `original-` 开头的中间文件。正式 JAR 包含私有命名空间的 Gson 和 MySQL 驱动，不包含 PacketEvents 或 PlaceholderAPI，不做混淆。

`.github/workflows/build.yml` 在 `main` 推送、面向 `main` 的 PR 或手动触发时构建。回归范围包括词典、玩家名与术语、计分板、物品、窗口、NMS 反射、偏好存储和重载。可用 PowerShell 运行 `build-tools/tests/verify-translation.ps1` 做 Java 8/21 隔离源码测试，再用 [静态验收脚本](build-tools/verify/README.md) 的 `-ArchiveOnly` 模式核对 JAR 和资源。脚本的两个 JDK 路径可通过参数指定。静态验收不执行成品插件，不启动游戏或服务器，也无法证明实际服内延迟。

## 兼容性说明

| 路径 | 识别方式与边界 |
|---|---|
| 客户端语言（不需要 PacketEvents） | 优先使用 Bukkit/Paper 或旧 `player.spigot()` 的语言 API，再尝试 NMS。未手选、未锁定的玩家在加入后第 20、60、160 tick 复核；若服务端提供 Bukkit 语言更改事件，也会在事件后补读。没有该事件的核心不会持续轮询。 |
| 1.8–1.16 的窗口 | 使用当前 `activeContainer`、window ID 及槽位列表。早期短字段 `c` 只接受经容器声明类、`List<Slot>` 类型共同确认的结构，不把物品快照列表当槽位。 |
| 1.17–1.21.x 的窗口 | 区分 Spigot 重新混淆的布局与 Mojang 命名。旧短字段组合须同时满足声明类、类型、修饰符、槽位元素类型；不会按字段顺序选第一个整数或列表。 |
| 26.x 的窗口 | 使用已知的 Mojang 命名结构（`containerMenu`、`containerId`、`slots`）。点击包解析上限是协议号 `777`；高于上限直接放行，不按相近版本猜包格式。这不影响语言识别。 |
| 入站保护 | 仅在启用 PacketEvents 且 `compat.validate-window-click` 为 `true` 时工作。只读最多 12 字节的点击包头，核对协议、窗口 ID、当前菜单和真实槽位数；协议不匹配（包括跨协议客户端）、菜单已切换、结构缺失或含糊时不取消原包。不拆整包物品/NBT，不扫描每个槽位。 |

反射查找与查找失败都按运行时类缓存，不下载 NMS jar、不硬链接某一版 CraftBukkit。改版核心缺少能力时，只放弃对应读取。公开签名参考：[1.8.8 映射](https://mappings.dev/1.8.8/index.html)、[1.20.1 容器](https://mappings.dev/1.20.1/net/minecraft/world/inventory/AbstractContainerMenu.html)、[26.1.2 Paper API](https://jd.papermc.io/paper/26.1.2/org/bukkit/event/inventory/InventoryEvent.html)。签名核对及离线回归不等于在每个小版本真服运行过。

语言优先级是：有效锁定 → 手选或已加载的偏好 → 本次连接自动识别的语言 → 默认语言。接入 PacketEvents 时，自动识别导致生效语言改变也会请求刷新已显示的物品和计分板；重复探测到相同语言不会重复刷新。

- `packets.enabled: false` 跳过整个 PacketEvents 注册；想禁用远程**翻译**，另设 `translation.provider: dictionary`。移除的是依赖下载，不是用户配置的翻译功能。
- 不要在服务器运行中使用 Bukkit `/reload`；优先使用 `/cpi18n reload` 重读配置。安装、更换或升级依赖请完整停服重启。
- `/cpi18n reload` 先检查候选配置、语言包和词典，MySQL 在后台尝试连接。校验、缓存读取或存储切换失败时保留原服务，请按日志修复后重试。启动时数据库不可用则临时使用内存；恢复后重载不会自动迁移这段时间的临时选择。MySQL 使用四条按 UUID 分配的顺序队列，每条最多复用一条连接。
