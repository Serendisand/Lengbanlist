# Lengbanlist 配置速览

配置文件分两份，改之前先确认自己要改的是哪一份：

| 文件 | 管什么 |
|------|--------|
| `config.yml` | 功能开关、广播、冻结规则、Web 面板、更新检查、各功能参数 |
| `storage.yml` | 数据库、数据保留策略、封禁缓存、本服标识 `server-name` |
| `models/_base.yml` | 所有模型文案的全局默认（模型文件只写覆写部分） |
| `broadcast.yml` / `chatconfig.yml` | 广播开关、间隔、模式与文案 / 违禁词与禁言规则 |
| `eula.yml` | 使用前需要同意的许可 |

旧版本写在 `config.yml` 里的 `database` 段与 `history-retention-days`，首次启动会自动迁移到 `storage.yml`。

---

## config.yml 主要字段

```yaml
prefix: "§f§l[§bLengbanlist§f§l]"   # 消息前缀
Model: "Default"                    # 当前模型（说话语气）
model-auto-detect: true             # 首次加载按系统语言自动选模型（zh→Default，其它→English）

features:                           # 每个功能都能单独关掉
                                    # 关掉后独立命令（/ban、/report 等）直接不注册，名字让给别的插件
                                    # /lban 的子命令（/lban freeze 等）无法单独注销，会提示"已被管理员禁用"
  ban: true                         # 封禁
  freeze: true                      # 冻结玩家（/lban freeze）
  # ……其余见 config.yml 内注释
  # 已外置的功能（vanish 等）不在这里：开关在各自扩展的 config.yml 里
  # 广播已回归核心，开关就是上面的 features.broadcast

freeze:
  block-commands: true              # 冻结期间禁止使用命令（防 /spawn /home 逃脱）
  allowed-commands: []              # 仍然放行的命令，装了登录插件可填 [login, register]

update-check:
  enabled: true                     # 更新检查
  mirrors: [...]                    # 镜像链，按顺序尝试

# 警告自动封禁（LBAC）
# 只统计未撤销、且在 window 时间窗口内的警告。
# 档位 = 有效警告数 / threshold（向下取整）：默认 3 次第 1 档，6 次第 2 档……
warn-escalation:
  enabled: true                     # 关掉后只记录警告，不自动封禁/解封
  threshold: 3                      # 每累计多少次警告升一档
  window: "30d"                     # 统计窗口；填 "0" 表示不限时间
  durations:                        # 第 1/2/3... 档时长；超出列表时沿用最后一项
    - "1d"
    - "7d"
    - "30d"
    - "90d"
    - "180d"
    - "365d"
  auto-unban: true                  # 有效警告低于 threshold 时自动解封
  broadcast: true                   # 自动封禁/解封是否全服广播
  reason: "LBAC自动封禁（累计{warnings}次警告，第{trigger}次触发）"
                                    # 可用占位符：{warnings}、{trigger}
```

### 举报 GUI 说明

- `/report`（无参数）只在 `features.chest-ui: true` 时打开在线玩家头颅列表；点击头颅进入预设理由界面，点理由直接提交（复用 `preset-reasons`，没配预设时回退聊天输入）。
- `/admin`、`/lban admin` 同样受 `features.chest-ui` 控制；关闭 GUI 开关时回退到原来的聊天栏管理列表。
- 举报管理界面的“警告”按钮复用 `preset-reasons`；不填预设也可以选“自定义原因”走聊天输入。
- 举报管理界面的“处罚举报人”可以暂时禁用其举报功能（1h/1d/7d/30d）或直接封禁；禁用记录存数据库，重启不丢。
- 举报提交冷却仍是 `report-cooldown-seconds`；另有 `report-rate-limit`（窗口内最多几条）防止刷举报。
- 网页申诉（`appeal.public-enabled`）的公开提交接口限制理由字数（`appeal.min-reason-length` / `appeal.max-reason-length`，默认 10 ~ 2000 字）与联系方式长度（最多 200 字），并由 Web 全局限流挡刷。

## Web 面板（config.yml 的 `web` 段）

```yaml
web:
  enabled: false                # 是否启用 Web 管理面板
  host: "127.0.0.1"             # 监听地址（127.0.0.1 仅本机，0.0.0.0 允许远程）
  port: 8080
  jwt-secret: "change-this-to-a-random-secret-key"  # 请改为随机字符串
  admin-username: "admin"
  admin-password: "lban123"     # 请及时修改
  operator-weight: 2147483647   # 操作者权重（免疫比较）
  allowed-origins: []           # CORS 白名单，留空不放开跨域
  rate-limit:                   # 全局限流：所有 /api 接口共用一份按 IP 的计数
    max-requests: 120           # 窗口内允许的请求数（<=0 表示不修改默认值）
    window-seconds: 60          # 统计窗口（秒）
  login-protection:             # 登录失败锁定，防暴力破解
    enabled: true
    max-failures: 5             # 连续失败多少次后锁定
    window-seconds: 300         # 失败计数窗口（秒）
    lockout-seconds: 300        # 锁定时长（秒），锁定期间返回 429
```

## 封禁提示与更新提示

两者都**没有独立配置文件**，文案由模型文件提供，开关在 `config.yml`：

```yaml
ban-screen: true          # 被处罚玩家看到的踢出提示
update-check:
  notify: true            # OP 进服时弹出三行更新提示
```

模型文件里对应的键：

```yaml
display-name: "胡桃"       # 提示首行展示名；Default 模型显示“系统”

messages:
  ban-screen:              # 封禁提示逐行文案
    - "§c{player} 已被 §e{model} §c封禁！"
    - "§7封禁理由：§f{reason}"
    - "§7封禁解除时间：§f{expires}"
    - "§7此封禁由：§f{staff} §7裁定"
    - ""
    - "§e请好好反思自己的行为"

  update-notice: |-        # 更新提示前两行
    §a{model} §7发现新版本：§e{current} §7-> §a{latest}
    §7{summary} §7| §a快去更新吧~
  update-link-text: "§b【点我去下载】"   # 第三行的链接文字
```

封禁提示占位符：`{player}` `{model}` `{staff}` `{reason}` `{expires}` `{duration}` `{type}` `{appeal}`。
更新提示占位符：`{model}` `{current}` `{latest}` `{headline}` `{summary}` `{features}` `{fixes}` `{improvements}` `{others}`。
`{summary}` 按提交规范自动归类：新功能（feat/add/feature/新增…）、问题修复（fix/hotfix/bug/修复…）、
优化改进（improve/refactor/perf/优化…）、其他（docs/style/chore/test 及未匹配项）。
所有网络请求都在异步线程完成，不会卡主线程。

## broadcast.yml 主要字段

```yaml
opensendtime: true   # 是否开启封禁人数循环广播（/lban toggle 改这里）
sendtime: 5          # 循环广播间隔（分钟，最小 1）
mode: random         # random = 随机抽取一条；orderly = 按列表顺序 1,2,3,4... 循环

messages:            # 广播文案列表
  - "..."            # 占位符：%s 玩家ID数、%i IP数、%t 总数、%online 在线人数、
                     #         %max 最大人数、%server 本服标识、%date 日期、%time 时间
default-message: "..."  # messages 为空时使用

# 展示样式（均为可选）
hover-title: "§a绳§b之§c于§d法§e！"   # 悬停在主消息上的文字
date-format: "yyyy-MM-dd"              # %date 的格式
time-format: "HH:mm"                   # %time 的格式
sound: ""                              # 广播音效，留空不播放
button:
  text: "§f【§b点§c击§d查§e看§f】"
  hover: "§a看看封禁列表§bawa"
  command: "/lban list"                # 留空则只发纯文本，不带按钮
```

> 旧版本放在 `config.yml` 的 `opensendtime` / `sendtime` 会在启动时自动迁移到 `broadcast.yml`。

## storage.yml 主要字段

```yaml
server-name: "default"              # 本服标识：多子服共用数据库时标记数据来源

sync:                               # 跨服同步，仅共享数据库（MySQL/MariaDB/PostgreSQL）生效，单机 SQLite 可整段忽略
  event-poll: true                  # 事件轮询开关。处罚变更时写一条事件，各子服按 poll-seconds 拉增量，只失效受影响的缓存
  poll-seconds: 1                   # 事件拉取间隔（秒，1~60）。调小=跨服生效更快、查库更频繁
  auto-sync: true                   # 兜底全量刷新开关
  interval-seconds: 60              # 全量刷新间隔（秒，最小 10）。事件表被清理、子服久断、拉取异常时靠它最终对齐
  event-retention-minutes: 60       # 事件表保留时长（分钟），超时事件由维护任务清理

database:
  type: "sqlite"                    # sqlite / mysql / mariadb / postgresql
  sqlite:
    file: "lengbanlist.db"
    synchronous: "NORMAL"           # WAL 落盘策略，NORMAL 为推荐值
    auto-vacuum: true
  retention:
    ip-history-days: 0              # IP 历史保留天数，0=永久
    history-days: 7                 # 处罚历史保留天数
  identity-backfill: true           # 启动后异步把历史记录里的玩家名补成对应 UUID，供改名归并查询；关掉不影响按名字查询
  cache:
    ban-ttl-seconds: 5              # 封禁缓存 TTL（多服共享库时的兜底刷新间隔）
    warn-ttl-seconds: 5
  mysql:
    host: "localhost"
    port: 3306
    database: "lengbanlist"
    username: "root"
    password: "password"
    pool-size: 10
  mariadb:        # 与 mysql 段同构，可整段省略（省略时沿用 mysql 段）
    host: "localhost"
    port: 3306
    database: "lengbanlist"
    username: "root"
    password: "password"
  postgresql:
    host: "localhost"
    port: 5432
    database: "lengbanlist"
    username: "postgres"
    password: "password"
    # 布尔字段（active / is_auto / revoked / success）在 PostgreSQL 里以 SMALLINT 存 0/1，
    # 与 MySQL、SQLite 保持同一套 SQL；用外部工具查库时按 0/1 比较，不要写 true/false。
```

> 多子服共用一份 MySQL / MariaDB / PostgreSQL 时：
> - 每台子服起个不同的 `server-name`，审计日志会记下每条操作来自哪台服（`/lban audit`、Web 面板可见）；
> - `database.retention.*` 建议只在一台子服开启清理，避免多台同时删数据；
> - 跨服秒级生效靠 `sync.event-poll`，建议保持开启；`sync.auto-sync` 是事件表被清理或子服长时间断连后的兜底对齐，不建议关闭。
