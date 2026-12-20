# cpi18n 1.5.4 配置与术语指南

原作者：SmallGodGold(Xiaol789zxc) · 维护者：XueBaiXD

以下路径相对服务器的 `plugins/cpi18n/`。先备份数据目录，再对照[内置配置](../src/main/resources/config.yml)修改 `config.yml`。示例是片段，**合并到已有节点**，不要重复定义 `storage` 或 `translation`。使用 UTF-8 无 BOM、空格缩进；含颜色代码、冒号或类似 `Yes`、`No` 的文本请加引号。

## 语言选择与存储

下面是新服使用本地文件保存手选语言、只查离线词典的示例。升级旧服时请保留原来的存储选择。

```yaml
default-locale: zh_cn
source-locale: en_us
languages: [en_us, zh_cn, zh_tw]
storage:
  type: file
translation:
  enabled: true
  provider: dictionary
```

- `languages` 控制启用的语言和菜单顺序；`default-locale` 必须在其中。`source-locale` 只是无法识别原文语言时的兜底，不决定玩家看到哪种语言。
- 玩家可用 `/lang` 选择，或用 `/lang zh_cn` 直接切换。有效的管理员锁定优先于手选偏好，其次是客户端自动识别，最后使用默认语言。`/lang reset` 清除手选记录，恢复跟随客户端，不解除管理员锁定。
- 修改菜单、帮助或命令文案，请编辑 `lang/<语言代码>.yml`，保留 `%prefix%`、`%name%` 等变量。参见[简体中文语言包](../src/main/resources/lang/zh_cn.yml)。其他插件界面里的固定译名才适合放进词典。

| `storage.type` | 适用情况 | 注意事项 |
|---|---|---|
| `file` | **1.5.4 新服默认**，单服在本地持久保存手选偏好 | 记录位于 `player-locales/<UUID>.txt`。保证目录可写，随服备份，不对外分享。 |
| `memory` | 仍支持旧配置，不需要落盘 | 重连和 `/cpi18n reload` 不等于卸载插件；卸载或停服后内存偏好丢失。 |
| `mysql` | 仍支持旧配置，使用已有数据库 | 保留 `storage.mysql` 下的连接选项和表前缀。真实凭据只填在服务器本地，数据库另做备份。 |

切换类型不会自动迁移旧记录。变更前先备份，若需回退，恢复原配置和对应存储的备份。`storage.cache-size` 和 `storage.cache-days` 管的是**译文缓存**，不是玩家偏好。

## 翻译范围与隐私

- 只需本地翻译：选 `translation.provider: dictionary`。选 `hybrid` 且启用 `translation.remote.enabled` 时，本地未完整命中的文本可能送往远程服务。脱敏不保证识别所有私密内容；不允许外发时用离线词典。
- 只需语言包和语言选择：`translation.enabled: false` 关闭翻译；若要完全停止发包处理，另设 `packets.enabled: false`。翻译其他插件的发包内容需要 PacketEvents；PlaceholderAPI 只用于占位符。可用 `/cpi18n dependency` 查看状态。
- 敏感界面建议保持 `translation.missing.enabled` 和 `translation.auto-prewarm.enabled` 关闭。不要公开 `temp.yml`、`untranslated.yml`、玩家偏好或锁定记录。命令可能被记录，示例、截图和诊断输出都应使用虚构数据；不要粘贴 API 密钥、数据库配置、玩家名、UUID、地址或私聊。

## 全局术语：给固定名称补译

例如让所有场景的 `Crystal Mine` 都显示为“水晶矿区”。先查现有定义，再添加并预览：

```text
/cpi18n terms check Crystal Mine
/cpi18n terms add Crystal Mine => 水晶矿区
/cpi18n test zh_cn Crystal Mine
```

导出服主增量词典：`/cpi18n terms export`（需要 `cpi18n.terms` 和 `cpi18n.terms.export`）。文件位于插件数据目录的 `exports/`，不包含合并的主词典和模块，不覆盖同名文件。分享前仍须人工检查。

多词原文或译文要在 `=>` 两侧留空格。命令写入增量词典，启用词典且保存应用成功后无需清缓存。要撤销这个覆盖，用 `/cpi18n terms remove Crystal Mine`，下层如有同名词条会重新生效。读词条需要 `cpi18n.terms`；添加、移除和重载词典还需 `cpi18n.terms.edit`。

批量编辑时，在主词典旁的增量文件（默认 `dictionary/terms.custom.yml`）中保留 `entries` 分组。第一条只给简体译文，第二条还指定反向英文和繁体译文：

```yaml
entries:
  "Crystal Mine": "水晶矿区"
  "Sky Island": {en: "Sky Island", zh_cn: "空岛", zh_tw: "空島"}
```

使用默认主词典路径时，同名词条按 **内置基础词典 → 已启用模块 → 磁盘主词典中的实际修改 → 增量词典** 合并，后者优先。`translation.server-profile` 选择预设，`translation.dictionary.modules` 按顺序追加模块；例如 `prison` 预设启用 `economy`、`enchantments`、`prison`。只想改本服译法时优先用增量文件。

## 场景术语：同一个词在不同位置有不同含义

将以下内容合并到 `config.yml` 的 `translation.context-terms`，替换原有空对象 `{}`。例如计分板上的 `Rank` 指矿阶，物品说明中则指所需等级：

```yaml
translation:
  context-terms:
    scoreboard:
      zh_cn:
        "Rank": {text: "矿阶", match: phrase, priority: 10}
    inventory:
      zh_cn:
        "Rank": "品质"
    item-lore:
      zh_cn:
        "Rank": "所需等级"
    chat:
      zh_cn:
        "The Pit": {translate: false}
        "Party Invite": {text: "组队邀请", match: exact}
```

- 规则按目标语言生效。`window`、`item-name`、`item-lore` 先用各自规则，再继承 `inventory`，最后回落到全局术语。其他场景包括 `chat`、`actionbar`、`title`、`subtitle`、`scoreboard`、`entity`、`tab`、`bossbar`。
- `phrase` 按词边界匹配，`exact` 匹配整段。同一场景中有重叠时，先选 `priority` 较高者（默认 0），再选较长的匹配。`translate: false` 保留命中的原文；需要跨场景保护的专名可用 `translation.protected-words`。
- 带数量的整句应使用 `translation.templates`，如 `You mined {amount} blocks` → `你挖掘了{amount}个方块`。变量只绑定可识别的值，不是任意通配符；各语言变量集合必须一致，每个变量只出现一次。自定义列表会替换默认列表，请在原列表中增补。

## 应用与排查

| 修改或问题 | 操作 |
|---|---|
| 手改词典或模块文件 | `/cpi18n terms reload`，不重载玩家存储。 |
| 修改 `config.yml`、语言包、场景规则或模板 | `/cpi18n reload`，再用 `/cpi18n validate` 查看配置诊断。不要使用 Bukkit 全局 `/reload`。 |
| 定位同名覆盖或格式错误 | `/cpi18n terms search Rank` 跨词典和场景搜索；`/cpi18n terms conflicts` 查覆盖和反向歧义；`/cpi18n terms validate` 查格式、重复键及变量。恢复备份后重新加载对应文件。 |
| 只想核对本服增量 | `/cpi18n terms list` 或 `/cpi18n terms find Mine`，不列出全部内置词条。 |

应用上面的场景示例后，用同一段虚构文本对比两个场景：

```text
/cpi18n trace zh_cn --context=scoreboard Rank: 12
/cpi18n trace zh_cn --context=item-lore Rank: 12
```

预期分别命中“矿阶”和“所需等级”。`test` 与 `trace` 只做本地预览，不发起远程请求或写缓存；`trace` 还显示来源和跳过原因。预览不模拟实际数据包的长度或计分板短译。若仅计分板显示不同，再检查 `packets.scoreboard.short-terms` 和 `layout`。
