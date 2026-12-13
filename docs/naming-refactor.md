# 全项目命名梳理对照表

> **状态（2026-12-13）**：Phase 1（核心内部类/方法）、Phase 2（API 新名 + 旧名
> `@Deprecated` 转发，契约版本升至 2.4.0）、Phase 4（`Utils` 拆分、`CommandSupport`
> 改名）已完成。Phase 3（`org.leng.object` / `org.leng.models` 包搬迁）仍需跟
> API 大版本发布，未执行。下表的“当前”列保留改造前的名字，便于对照。
>
> 目的：把"缩写多、动宾不清、getter 与格式化方法混用"的命名统一成一眼能看懂的风格。
> `lengbanlist-api` 里的公开类型/方法改名时，旧名一律保留 `@Deprecated` 转发，
> 所有已发布的扩展无需重新编译。

## 一、总体规则

| 类别 | 建议规则 | 反例 |
| --- | --- | --- |
| 包名 | 用完整单词，不用缩写 | `net` → `network` |
| 布尔方法 | `is` / `has` / `can` / `should` 开头 | `enabled()` → `isEnabled()` |
| 取值方法 | 返回字段用 `getXxx()`，返回计算结果用 `resolveXxx()` / `findXxx()` | `ids()` → `getRegisteredIds()` |
| 格式化方法 | 返回给玩家看的文案统一 `formatXxx()` | `getRemainingTime()` 实际返回文案 |
| 事件回调 | Bukkit 事件/生命周期用 `onXxx()` | 返回文案的方法不要叫 `onXxx` |
| 工厂方法 | `createXxx()` / `of()` / `fromXxx()` | `item()`、`head()` |
| 缩写 | 方法名里 `IP` 写成 `Ip`，`GUI` 写成 `Gui`，避免 `FC`、`Mgr`、`Cfg` | `getBroadcastFC()` |
| 工具类 | 不叫 `Utils`；按职责拆成 `MessageUtils`、`PermissionUtils` 等 | `Utils` |

## 二、包名

| 当前 | 建议 | 原因 | 影响面 |
| --- | --- | --- | --- |
| `org.leng.net` | `org.leng.network` | `net` 是 Java 网络库的常见包名，单独出现容易被误解；完整单词更直白 | 核心内部 |
| `org.leng.service` | `org.leng.service`（保留） | `service` 本身是常规分层名；真正的问题是里面混了 `*Task`，建议拆出 `org.leng.task` | 核心内部 |
| `org.leng.service.ExpiryReminderTask` | `org.leng.task.ExpiryReminderJob` | 定时任务从业务服务包里拆出去 | 核心内部 |
| `org.leng.object` | `org.leng.model.entry` | `object` 太泛；这些是领域数据记录 | **API 破坏** |
| `org.leng.models` | 并入 `org.leng.model` | 与 `org.leng.object` 语义重叠，`models` 只放 `Model` 接口 | **API 破坏** |
| `org.leng.util` | 保留，但按职责拆子包 | 现在时间、IP、消息、调度、bStats 全堆在一起 | 核心内部 |
| `org.leng.util`（时间） | `org.leng.util.time` | 见上 | 核心内部 |
| `org.leng.util`（IP） | `org.leng.util.ip` | 见上 | 核心内部 |
| `org.leng.util`（消息） | `org.leng.util.message` | 见上 | 核心内部 |
| `org.leng.util`（调度） | `org.leng.util.scheduler` | 见上 | 核心内部 |
| `org.leng.integration` | 保留 | 放外部平台对接，语义清楚 | — |
| `org.leng.gui` / `web` / `storage` / `command` / `listener` | 保留 | 都是常规分层名 | — |

## 三、类名

| 当前 | 建议 | 原因 | 影响面 |
| --- | --- | --- | --- |
| `Utils` | 拆成 `MessageUtils`、`PermissionUtils`、`CommandTextUtils` | 一个类承担消息、权限、点击组件、参数转义，职责不清 | 核心内部 |
| `ConsoleText` | `ConsoleMessages` | 它不是"文本"，而是按 key 取控制台文案 | 核心内部 |
| `ErrorLog` | `ErrorReporter` | `record()` 写入并限流，叫 Logger/Reporter 更准确 | 核心内部 |
| `Metrics` | `BStatsMetrics` | 避免和业务指标混淆 | 核心内部 |
| `PlayerProfileHelper` | `PlayerProfileResolver` | 做的是缓存+查询，不是"helper"杂项 | 核心内部 |
| `SchedulerUtils` | `ServerScheduler` | 统一封装 Bukkit/Folia 调度 | 核心内部 |
| `TimeUtils` | `TimeFormats`（或 `DurationFormatter`） | 大部分方法是格式化，不是通用时间工具 | 核心内部 |
| `IpMatcher` | `IpPatternMatcher` | 做的是 IP/CIDR/通配符匹配 | 核心内部 |
| `GuiKit` | `GuiItemFactory` | 创建物品、读 action、播放点击音 | 核心内部 |
| `GuiSessionManager` | `GuiSessionStore` | 存的是页码/视图状态，不是"管理"一切 | 核心内部 |
| `WizardManager` | `ChatWizardManager` | 明确是聊天栏向导 | 核心内部 |
| `CustomModel` | `YamlModel` | 从 YAML 读文案的 `Model` 实现 | 核心内部 |
| `BroadcastManager` | `BanStatsBroadcaster` | 广播什么、由谁广播，一眼可见 | 核心内部 |
| `BanMutationFeedback` | `BanResultFeedback` | 反馈的是操作结果 | 核心内部 |
| `PlayerIpService` | `PlayerIpHistoryService` | 记录/查询玩家历史 IP | 核心内部 |
| `MuteCommandBlockPolicy` | `MutedCommandPolicy` | 禁言期间的指令拦截策略 | 核心内部 |
| `ExpiryReminderTask` | `ExpiryReminderJob` | 与 `service` 包拆分呼应 | 核心内部 |
| `DatabaseDialect` | `SqlDialect` | 更常见、更准确 | 核心内部 |
| `SchemaMigrations` | `DatabaseSchemaMigrator` | 动宾清晰 | 核心内部 |
| `FeatureCommand` | `FeatureGatedCommand` | 强调受功能开关门控 | 核心内部 |
| `CommandSupport` | `CommandArguments`（解析部分） | 目前混了参数解析和提示文案 | 核心内部 |
| `LuaExtCommand` | `LuaExtensionCommand` | `Ext` 缩写不直白 | 核心内部 |
| `LuaLoader` | `LuaExtensionLoader` | 明确加载的是什么 | 核心内部 |
| `LuaFacade` | `LuaApiFacade` | 明确暴露给 Lua 的 API | 核心内部 |
| `LuaValues` | `LuaValueConverter` | 做的是类型转换 | 核心内部 |
| `ExtensionCloudManager` | `ExtensionMarketClient` | 它是市场/远程仓库客户端 | 核心内部 |
| `ModelCloudManager` | `ModelMarketClient` | 同上 | 核心内部 |
| `AutoUpdateManager` | `AutoUpdater` | 短且准确 | 核心内部 |
| `GitHubUpdateChecker` | `GitHubReleaseClient` | 不只"检查"，还取下载地址/哈希 | 核心内部 |
| `IpGeoLookup` | `IpGeoLocator` | 动宾更顺 | 核心内部 |
| `DownloadSettings` | `DownloadOptions` | 配置对象常用 Options | 核心内部 |
| `DownloadService` | `HttpDownloader` | `Service` 太泛，且包名是 network | 核心内部 |
| `HttpTransport` | `HttpRequester` | 统一出站请求入口 | 核心内部 |
| `MirrorChain` | `DownloadMirrors` | 一组下载镜像 | 核心内部 |
| `MirrorSpec` | `MirrorEndpoint` | 一个镜像地址配置 | 核心内部 |
| `MirrorType` | `MirrorKind` | `Type` 太泛 | 核心内部 |
| `AuthManager` | `WebAuthManager` | 明确是 Web 鉴权 | 核心内部 |
| `CoreService` | `LengbanlistCoreService` | 避免与业务 service 混淆 | 核心内部 |
| `ExtensionInstallRecord` | `ExtensionInstallRegistry` | 它维护安装记录，不只是"一条记录" | 核心内部 |
| `BuiltinExtensions` | `BuiltinFeatureCatalog` | 它同时是功能键与命令声明表 | 核心内部 |
| `PunishmentGate` | `PunishmentAccessGate` | 明确是"能不能罚"的准入闸门 | 核心内部 |
| `DurationPolicy` | `AutoDurationPolicy` | 明确是 `auto` 时长策略 | 核心内部 |
| `HookRegistryImpl` | `ExtensionHookRegistry` | 去掉 Impl 后缀 | 核心内部 |
| `ExtensionContextImpl` | `DefaultExtensionContext` | Java 常见命名 | 核心内部 |

## 四、方法名（公共 API 优先）

### 4.1 `org.leng.api`（改名会破坏扩展）

| 当前 | 建议 | 原因 |
| --- | --- | --- |
| `Messages.current()` | `getCurrentModel()` | `current()` 太短，不知道取的是什么 |
| `Messages.currentName()` | `getCurrentModelName()` | 同上 |
| `Messages.currentNameOr(fallback)` | `getCurrentModelNameOrDefault(fallback)` | 避免 `Or` 这种口语后缀 |
| `Messages.prefix()` | `getMessagePrefix()` | 明确是聊天前缀 |
| `LengbanlistCore.apiVersion()` | `getApiVersion()` | getter 规范 |
| `CommandSpec.sub(...)` | `CommandSpec.subcommand(...)` | 完整单词 |
| `BanEntry.getTime()` / `getEndTime()` | `getExpiresAtMillis()` | 两个方法返回同一个值，`time` 语义不明；旧名保留 `@Deprecated` 转发 |
| `BanIpEntry.getTime()` / `getEndTime()` | `getExpiresAtMillis()` | 同上 |
| `MuteEntry.getTime()` / `getEndTime()` | `getExpiresAtMillis()` | 同上 |
| `FreezeEntry.key()` | `storageKey()` | 明确是存储键 |
| `Model.toggleBroadcast(boolean)` | `formatBroadcastToggle(boolean)` | 返回的是文案，不是执行动作 |
| `Model.reloadConfig()` | `formatReloadSuccessMessage()` | 同上 |
| `Model.addBan(...)` / `removeBan(...)` | `formatBanAdded(...)` / `formatBanRemoved(...)` | 容易被误认为真的执行封禁 |
| `Model.addMute(...)` / `removeMute(...)` | `formatMuteAdded(...)` / `formatMuteRemoved(...)` | 同上 |
| `Model.addBanIp(...)` / `removeBanIp(...)` | `formatIpBanAdded(...)` / `formatIpBanRemoved(...)` | 同上 |
| `Model.addWarn(...)` / `removeWarn(...)` | `formatWarnAdded(...)` / `formatWarnRemoved(...)` | 同上 |
| `Model.onKickSuccess(...)` / `onFreeze(...)` / `onUnfreeze(...)` / `onVanish(...)` / `onReportBan(...)` / `onEscalatedBan(...)` | `formatKickSuccess(...)` / `formatFreeze(...)` / … | `onXxx` 是事件回调的命名，这些方法只返回文案 |
| `Model.getImmunityDenied(...)` | `formatImmunityDenied(...)` | 返回文案 |
| `Model.getConsole(key)` | `getConsoleMessage(key)` | 明确是控制台文案 |

### 4.2 核心（不涉及扩展契约）

| 当前 | 建议 | 原因 |
| --- | --- | --- |
| `Lengbanlist.prefix()` | `getMessagePrefix()` | getter 规范 |
| `Lengbanlist.consoleText(...)` | `getConsoleMessage(...)` | 同上 |
| `Lengbanlist.vanishedCount()` | `getVanishedPlayerCount()` | 同上 |
| `Lengbanlist.canSeeVanished(player)` | `canSeeVanishedPlayers(player)` | 动宾更完整 |
| `Lengbanlist.isFeatureActive(key)` | `isFeatureAvailable(key)` | 区分"已安装且开启"与"配置开关" |
| `Lengbanlist.isFeatureEnabled(key)` | `isFeatureSwitchOn(key)` | 只回答配置里的布尔值 |
| `Lengbanlist.sendFeatureDisabled(sender)` | `sendFeatureDisabledMessage(sender)` | 明确发的是消息 |
| `Lengbanlist.getHitokoto()` | `fetchRandomQuote()` | 网络请求 + 兜底，不是 getter |
| `Lengbanlist.isFolia()` | `isFoliaServer()` | 明确判断对象 |
| `ExtensionRegistry.hook(feature, type)` | `getHook(feature, type)` | getter 规范 |
| `ExtensionRegistry.ids()` | `getRegisteredExtensionIds()` | 明确返回什么 |
| `ExtensionRegistry.ownerOf(feature)` | `getFeatureOwnerId(feature)` | `ownerOf` 太口语 |
| `CommandRegistry.refresh()` | `refreshCommands()` | 明确刷新什么 |
| `CommandRegistry.specs()` | `getCommandSpecs()` | getter 规范 |
| `CommandRegistry.declareFeatureForUsage(usage)` | `findDeclaredFeatureForUsage(usage)` | 返回查找结果 |
| `BuiltinExtensions.registerAll(...)` | `registerCommandProviders(...)` | 明确注册的是什么 |
| `BuiltinExtensions.registerFeatures(...)` | `registerFeatureOnlyProviders(...)` | 同上 |
| `PunishmentGate.canPunish(weight, target)` / `canPunishTarget(...)` | 合并为 `canPunish(operatorPriority, target)` | 两个重载语义重复 |
| `PunishmentGate.staffWeight(sender)` | `getStaffPriority(sender)` | `weight` 容易误解为权重数值 |
| `PunishmentGate.webOperatorWeight()` | `getWebOperatorPriority()` | 同上 |
| `DurationPolicy.legacyWarnBased(...)` | `resolveLegacyWarnDuration(...)` | 动宾清晰 |
| `GuiKit.item(...)` | `createItem(...)` | 工厂方法 |
| `GuiKit.head(...)` | `createPlayerHead(...)` | 同上 |
| `GuiKit.fill(...)` | `fillEmptySlots(...)` | 明确填充范围 |
| `GuiKit.click(...)` | `playClickSound(...)` | 明确有副作用 |
| `GuiKit.action(item)` / `data(item)` / `extra(item)` | `getActionId(item)` / `getActionData(item)` / `getExtraData(item)` | getter 规范 |
| `GuiKit.shortId(id)` | `shortenId(id)` | 动词 |
| `GuiKit.statusText(status)` | `formatStatusText(status)` | 返回文案 |
| `GuiKit.wrap(text, width)` | `wrapText(text, width)` | 动宾清晰 |
| `GuiSessionManager.clear(player)` | `clearSession(player)` | 明确清的是会话 |
| `WizardManager.start(...)` | `startWizard(...)` | 明确启动什么 |
| `WizardManager.handle(...)` | `handleChatInput(...)` | 明确处理聊天输入 |
| `WizardManager.clear(player)` | `cancelWizard(player)` | 明确是取消 |
| `Utils.broadcast(message)` | `broadcastToServer(message)` | 明确范围 |
| `Utils.canUse(plugin, player, permission, feature)` | `hasPermissionAndFeature(...)` | 返回布尔，语义完整 |
| `Utils.clickableText(text, command)` | `createCommandButton(...)` | 工厂方法 |
| `Utils.clickableUrl(text, url)` | `createUrlButton(...)` | 同上 |
| `TimeUtils.timestampToReadable(ts)` | `formatTimestamp(ts)` | 格式化方法 |
| `TimeUtils.formatIssuedDuration(start, end)` | `formatDurationBetween(start, end)` | 明确两端 |
| `TimeUtils.getRemainingTime(end)` | `formatRemainingTime(end)` | 实际返回 String，不是 long |
| `TimeUtils.formatRemaining(end)` / `isValidTime` / `isValidTimeFormat` | 合并重复方法 | 同一语义多套名字 |
| `PlayerIpService.isRealIP(ip)` | `isPublicIp(ip)` | 判断的是公网/非保留地址 |
| `PlayerIpService.saveIP(player)` | `savePlayerIp(player)` | 缩写与动宾规范 |
| `PlayerIpService.getIP(player)` | `getPlayerIp(player)` | 同上 |
| `ExtensionCloudManager.enabled()` / `repo()` / `branch()` / `mirrors()` | `isEnabled()` / `getRepository()` / `getBranch()` / `getMirrors()` | getter/布尔规范 |
| `ExtensionCloudManager.cachedIndexOnly()` | `getCachedIndex()` | 明确返回缓存 |
| `ExtensionCloudManager.targetOf(info)` | `getInstallTarget(info)` | 明确目标 |
| `ExtensionCloudManager.pluginsDir()` / `extensionsDir()` | `getPluginsDirectory()` / `getExtensionsDirectory()` | 完整单词 |
| `ModelCloudManager` 同类方法 | 同上 | 两个市场客户端命名保持一致 |
| `LuaLoader.extensions()` / `failures()` / `directory()` | `getLoadedExtensions()` / `getLoadFailures()` / `getDirectory()` | getter 规范 |
| `LuaExtension.enabled()` / `disabledReason()` | `isEnabled()` / `getDisabledReason()` | 布尔/getter 规范 |
| `LuaSandbox.globals()` | `getGlobals()` | getter 规范 |
| `ExtensionInstallRecord.file()` / `get()` / `put()` | `getFile()` / `find(id)` / `record(...)` | 明确操作 |
| `CustomModel.raw(key)` / `msg(...)` / `msgOr(...)` / `placeholders(...)` | `getRawText(key)` / `formatMessage(...)` / `formatMessageOr(...)` / `createPlaceholderMap(...)` | 缩写与职责不清 |

## 五、建议的落地顺序

| 阶段 | 内容 | 风险 | 建议 |
| --- | --- | --- | --- |
| Phase 0 | 本次广播相关命名（已顺手改） | 无 | 直接保留 |
| Phase 1 | 核心内部类/方法改名，不碰 `lengbanlist-api` | 低 | 单独提交，便于 review |
| Phase 2 | `lengbanlist-api` 增加新名字 + 旧名字 `@Deprecated` 转发 | 中 | 扩展可继续编译，一个版本后再删旧名 |
| Phase 3 | 包名/类名搬迁（`org.leng.object`、`org.leng.net` 等） | 高 | 必须跟 API 大版本发布，提前通知扩展作者 |
| Phase 4 | `Utils` 拆分、`service` 包拆分任务类 | 中 | 与 Phase 1 一起做，避免重复改 import |

## 六、本次广播改造已应用的命名

| 旧名 | 新名 |
| --- | --- |
| `getBroadcastFC()` | `getBroadcastConfig()` |
| `isBroadcastEnabled()` | `isAutoBroadcastEnabled()` |
| `setBroadcastEnabled(...)` | `setAutoBroadcastEnabled(...)` |
| `BroadcastManager.pickTemplate()` | `chooseMessageTemplate()` |
| `BroadcastManager.render(...)` | `renderMessage(...)` |
| `BroadcastManager.send(...)` | `sendToPlayer(...)` |
| `BroadcastManager.applyPlaceholders(...)` | `replacePlaceholders(...)` |
| `BroadcastManager.applyHover(...)` | `attachHoverText(...)` |
| `BroadcastManager.color(...)` | `translateColorCodes(...)` |
| `BroadcastManager.playSound(...)` | `playBroadcastSound(...)` |
| `BroadcastManager.formatNow(...)` | `formatCurrentDateTime(...)` |
| `BuiltinExtensions.registerBuiltinServices(...)` | `registerBuiltinServiceHooks(...)` |
