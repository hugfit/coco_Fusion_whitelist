# Offline Whitelist（离线白名单）

一个 **仅服务端** 的 Fabric mod（无需客户端安装）。

它让服务器在 **保持 `online-mode=true`（正版验证默认开启，不做任何修改）** 的前提下，
通过 mod 自己单独维护的一份白名单，允许指定的 **离线玩家** 也能加入服务器。

## 工作原理

Minecraft 26.x 中，在线模式下客户端也要参与 Mojang 会话验证：服务器发起密钥交换时
会告知客户端"需要认证"，离线客户端在本地验证失败后会自行断开，根本走不到服务端的
验证回调。因此本 mod 在登录握手的最开始（`ServerLoginPacketListenerImpl#handleHello`）
进行拦截：

1. 服务器为在线模式（`online-mode=true`）且玩家名在本 mod 白名单中
   → 直接走原版的 **离线验证分支**（与 `online-mode=false` 时的握手完全一致），
   使用离线 UUID（`MD5("OfflinePlayer:" + 玩家名)`，UUID v3，与原版离线 UUID 算法相同）进服；
2. 其余玩家完全不受影响，仍走完整的正版验证流程，UUID 保持不变。

## 安装

- Minecraft **26.4 ~ 26.4.1**（同版本热修复 26.4.x 亦可）
- **Fabric Loader ≥ 0.20.1**
- **Fabric API**（任意 26.4 版本）
- 服务端 Java **25**
- 把 `offlinewhitelist-1.0.0.jar` 放进服务器 `mods/` 目录即可，**客户端不需要装**


本mod版本更新将至少与游戏本体更新速度同步，通常将于新版本发布的当天或次日发布新版本进行支持，期间不定期进行功能更新或修复更新。对pre版本的更新通常采用发布 Pre-release 的方式进行更新支持。

## 版本 
| 服务器版本 | fabric-api | 本mod版本 |
|---|---|---|
| 26.4 | 0.169.3+26.4 | [1.0.3](https://github.com/hugfit/coco_Fusion_whitelist/releases/download/v1.0.3/offlinewhitelist-1.0.3.jar) |
| 26.4.1 | 0.170.0+26.4.1 | [1.0.3-mc26.4.1](https://github.com/hugfit/coco_Fusion_whitelist/releases/download/v1.0.3/offlinewhitelist-1.0.3-mc26.4.1.jar) |


## 使用

重启后服务器会用指令管理白名单（需要 OP 权限等级 3，即管理员）：

| 指令 | 说明 |
| --- | --- |
| `/offlinewhitelist add <玩家名>` | 加入白名单并**自动生成随机密码**（只在回显中出现一次，请线下转交玩家） |
| `/offlinewhitelist add <玩家名> <密码>` | 用自定义密码加入白名单（密码会留在命令历史，更推荐上面的方式） |
| `/offlinewhitelist password <玩家名> [新密码]` | 重置密码（省略则随机生成；会使该玩家的会话立即失效） |
| `/offlinewhitelist clearpass <玩家名>` | 取消密码保护（**有冒用风险**，不建议） |
| `/offlinewhitelist remove <玩家名>` | 从白名单移除 |
| `/offlinewhitelist list` | 查看白名单（含密码保护状态） |
| `/offlinewhitelist check <玩家名>` | 查询某玩家是否在白名单中 |
| `/offlinewhitelist reload` | 重新从磁盘加载白名单文件 |
| `/login <密码>` | 白名单玩家进服后的密码验证（所有玩家可用，无需 OP） |
| `/passwd <旧密码> <新密码>` | 白名单玩家本人修改密码（所有玩家可用，需先通过 `/login`；未验证时凭旧密码验证成功即直接改密并完成登录） |

## 防冒用机制

白名单按玩家名放行，而离线模式下任何人都能声称任意名字，因此**默认启用密码保护**：

1. 玩家进服后处于"未验证"状态：**可以移动（行走/下落/视角），但无法聊天、执行命令（`/login` 除外）、
   与方块/实体交互、挖掘/放置、使用物品、操作物品栏**；
2. 移动放行是刻意设计：26.4 服务端每 tick 会把玩家吸附到由移动包刷新的反作弊回滚锚点，
   若拦截移动包，空中掉线重连的玩家会被钉死在半空（服务端锚点冻结、客户端正常下坠，最终被
   "滞空"检查踢出）。移动本身不产生任何游戏进展，且未验证玩家可被其他玩家/生物正常攻击；
3. 必须在 **60 秒** 内执行 `/login <密码>` 完成验证，超时被踢出（移动放行不影响超时计时）；
4. 密码**连续输错 5 次**被踢出；
5. 验证成功后获得 **10 分钟同 IP 会话**，期间同 IP 重连免输密码；
6. 密码只以 **PBKDF2WithHmacSHA256**（120000 次迭代 + 随机盐）哈希形式存储在
   `config/offlinewhitelist.json`，文件泄露也不泄露明文密码；
7. 管理员 `password` 重置密码时，该玩家已发放的会话立即失效；
8. **玩家本人可用 `/passwd <旧密码> <新密码>` 修改密码**（新密码 6~32 个字符、不能与旧密码相同）。
   条目未启用密码保护时玩家不能自行设置密码——否则攻击者可抢先改密锁死真玩家，
   此时应由管理员 `password` 设置。改密后所有既有会话立即失效。

正版玩家完全不受上述机制影响（不经过本 mod 的登录分支）。
仍需注意：请只把"需要离线进入"的名字加入白名单——白名单里的名字即使有人用
正版客户端连接，也会走离线分支并被要求输入密码。

白名单存储在 `config/offlinewhitelist.json`（相对服务器目录），与原版 `whitelist.json`
**完全独立**，格式如下（uuid 字段记录该玩家名的离线 UUID，仅供参考）：

```json
{
  "entries": [
    {
      "name": "Steve",
      "uuid": "6f2df9a5-3fa5-3af5-8e32-f2c3a30e29e6",
      "passwordHash": "ghX0V6oOXXn4vdEdinJxjSA56/n49qPhmQiGbir6cQNwkrk3lhjxpNUe3I6iA5F/",
      "addedAt": "2026-12-12T08:00:00Z"
    }
  ]
}
```

`passwordHash` 为 PBKDF2 哈希（盐+密钥，Base64），不含明文；`null` 表示该条目未启用密码保护。

## 注意事项

- **玩家名匹配不区分大小写**。
- 白名单按玩家名匹配，加入白名单后该名字将以 **离线身份（离线 UUID）** 进服，
  即使这台机器上有人用正版账号登录同一名字也会拿到离线 UUID。请只把"需要离线进入"
  的名字加入本白名单；正版玩家正常走验证即可，无需加入本白名单。
- 离线玩家的**皮肤还原**：本 mod 在登录握手阶段按名字向 Mojang 官方服务查询该玩家
  的正版签名皮肤（textures 属性），注入到离线档案后随玩家信息包广播——其他客户端
  看到的皮肤与正版一致（玩家本人使用的本地皮肤不受影响）。查询自带内存缓存
  （成功 1 小时 / 名字不存在或失败 10 分钟），名字无对应正版账号或网络故障时
  静默使用默认皮肤，不阻断登录。聊天签名相关功能（举报等）对离线玩家不可用，
  属正常现象。
- **原版白名单（注意，26.4 默认开启！）**：26.4 起 `server.properties` 的 `white-list`
  默认为 `true`（旧版本默认 false）。这意味着**不在原版 `whitelist.json` 里的玩家
  （包括正版玩家）都会被原版以 not_whitelisted 拒绝**——这正是"正版玩家也进不来"的
  常见原因。处理方式二选一：
  - 正版玩家较少：用 `/whitelist add <玩家>` 逐个加入原版白名单；
  - 正版玩家较多：在 `server.properties` 里设 `white-list=false` 后重启。
  本 mod 白名单中的玩家（密码保护的离线玩家）**自动绕过原版白名单检查**，
  封禁/IP 封禁/满员等其他检查不受影响。服务器启动时若检测到 `white-list=true`
  会在日志中给出提醒。
- 封禁（ban）仍然有效：离线玩家同样受 `banned-players.json` 约束。
- 离线 UUID 与同名的离线服数据互通（UUID 算法一致），从离线服迁移过来的
  玩家数据（世界/成就等按 UUID 存储）可直接沿用。

## 构建

需要 Java 25 与网络：

```
./gradlew build
```

产物位于 `build/libs/offlinewhitelist-1.0.0.jar`。

## 技术细节（26.4）

- 登录放行：注入 `net.minecraft.server.network.ServerLoginPacketListenerImpl#handleHello`
  （`@Inject(HEAD, cancellable=true)`），命中白名单时调用原版私有的
  `startOfflineClientVerification(UUIDUtil.createOfflineProfile(name))` 并取消原逻辑；
  通过 access widener（`official` 命名空间）开放该方法。放行前由 `SkinService` 直连
  Mojang 官方端点（api.mojang.com 名字→UUID、sessionserver.mojang.com 取签名档案）
  为离线档案补充正版签名 textures 属性（皮肤还原，UUID 保持离线不变）。
- 原版白名单绕过：`@Redirect` `PlayerList#canPlayerLogin` 内的 `isWhiteListed` 调用，
  本 mod 白名单玩家直接放行（登录阶段与配置阶段两处调用点同时覆盖）。
- enforce-secure-profile 处理：online-mode=true 时该开关恒生效，离线玩家没有签名会话，
  原版默认的 `Decoder.unsigned` 会在其首次聊天时踢出（MISSING_PROFILE_KEY）。
  注入 `ServerGamePacketListenerImpl` 构造器尾部，为白名单玩家替换为接受未签名消息的
  解码器；正版玩家不受影响。
- 聊天会话更新跳过：正版客户端进服后会发送 `ServerboundChatSessionUpdatePacket`
  （内含 Mojang 签名的档案公钥，签名覆盖正版 UUID）。离线验证玩家的服务端 UUID 与之
  不符，签名校验必然失败并被踢出（"无效的玩家档案公钥签名"）。对白名单玩家在
  `handleChatSessionUpdate` HEAD 取消处理；聊天随后走未签名通道。
- 安全聊天标志修正：登录包 `ClientboundLoginPacket` 的 enforceSecureProfile 标志
  （`PlayerList#placeNewPlayer` 内读取）决定客户端是否进入签名聊天模式。若为 true，
  正版客户端会对每条聊天附带消息链确认（引用其正版签名链），与服务端的未签名广播
  不匹配，`LastSeenMessagesValidator` 校验失败并以"聊天验证错误"踢人。对白名单玩家
  将该标志置为 false（等同原版离线服行为），并同步放开未签名命令的签名强制检查。
- 密码验证：注入 `ServerGamePacketListenerImpl` 的 `handleChat` / `handleChatCommand` /
  `handleSignedChatCommand` / `handleCustomCommandSuggestions` / `handleMovePlayer` /
  `handleInteract` / `handlePlayerAction` / `handleContainerClick` / `handleUseItemOn` /
  `handleUseItem`，未验证状态下全部取消（`/login` 命令除外）；
  进服/退服走 Fabric 的 `ServerPlayConnectionEvents`，超时检查走 `ServerTickEvents`。
- 权限检查使用 26.4 新的可序列化形式：
  `Commands.hasPermission(new PermissionCheck.Require(new Permission.HasCommandLevel(PermissionLevel.ADMINS)))`。
- fabric.mod.json：`environment: "server"`，依赖 `fabricloader >= 0.20.1`、`minecraft ~26.4`、`java >= 25`。
