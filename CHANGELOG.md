# 更新记录

## 0.3.3 — 2026-12-26

### 修复

- 移除密码错误次数限制：`LoginConfigurationTask` 不再累计失败次数，也不再因为达到
  `maxLoginAttempts` 断开登录；密码错误只返回“密码错误，请重试。”，玩家可以继续输入。
  `maxLoginAttempts` 配置项为兼容保留，但不再用于进服前登录限制。
- 支持验证中取消：`McsgateLoginScreen` 的“取消”按钮在“正在验证……”阶段仍然可用，
  ESC 取消也不再被等待状态阻止。
- 避免验证阶段卡住客户端：PBKDF2 密码证明计算从客户端渲染线程移到后台线程，计算完成后
  再切回客户端主线程发送证明；已取消或过期的计算结果会被丢弃。
- 修复取消登录卡死：取消时 `ClientLoginBridge` 先尽力发送取消包，随后立即关闭客户端
  本地连接，不等待服务端回包或配置任务结束；服务端收到取消仍会断开并拒绝进入世界。
- 服务端登录任务在客户端连接已经断开时立即清理，不再保留到登录超时。

### 验证

- 密码错误次数不再触发断开；取消按钮在验证中可用；取消后连接由客户端主动关闭。
- 运行目标保持 Minecraft 1.21.1 / NeoForge 21.1.266 / Java 21。

### 构建

- 产物：`build/libs/mcsgate-0.3.3.jar`。

## 0.3.2 — 2026-12-23

### 登录流程重构：进入世界前完成认证

- 0.3.1 在玩家进入世界后触发 `PlayerLoggedInEvent` 时才认证；这期间玩家（及其 Numen AI）
  已经位于世界和模组上下文中。0.3.2 把玩家密码认证提前到连接配置阶段（configuration
  phase）：玩家必须先通过 MCSGate 登录，服务端才放行进入 Play/世界。
- 新增 `com.mcsgate.net`：配置阶段登录请求（`LoginRequestPayload`）、客户端证明/取消
  （`LoginResponsePayload`）、结果提示（`LoginResultPayload`）和强制登录配置任务
  `LoginConfigurationTask`。
- 新增客户端界面 `com.mcsgate.client.McsgateLoginScreen`：类似连接证书验证界面，在客户端
  连接服务器时显示。账号名从服务端连接握手读取并只读显示，界面只有一个密码输入框和
  “登录 / 取消”按钮，没有“跳过”。取消会通知服务端拒绝连接。
- 登录界面不要求账号输入，也不依赖启动器；只要客户端和服务端都安装 MCSGate 即可。

### 密码传输与拒绝条件

- 服务端先检查账号存在且未封禁，然后把该账号密码哈希的迭代次数、盐和本次连接的随机 nonce
  发给客户端；客户端用密码做 PBKDF2 后提交 HMAC-SHA256 证明。密码本身不经过聊天或网络
  明文传输。
- 认证失败会在进入世界前处理：未注册直接断开并提示使用 `mcsctl` 注册；封禁直接拒绝；
  密码错误次数达到 `maxLoginAttempts` 会断开；超过 `loginTimeoutSeconds` 会超时断开；
  界面取消也会断开。
- 进入世界后不再存在登录冻结期；因此移除 `LoginState` 冻结系统、旧的游戏内 `/login`、
  `/l`、`/register`、`/reg`、`/autologin` 命令和启动器自动登录
  `LauncherLogin`。保留游戏内 `/changepwd`，以及 TCP API 的用户管理、启动器令牌和清单接口。
- 由于认证已经前移，原先针对 Numen 服务端假玩家的 `NumenCompat` 特判不再需要：
  `NumenPlayer` 同伴不走客户端连接配置阶段，也不会触发玩家登录认证。无论是否安装 Numen，
  都无需额外兼容判断。

### 保持不变

- 真玩家的账号库、封禁、密码哈希格式、TCP API、QQ bridge 事件和游戏事件收集保持不变。
- 注册仍通过 TCP API / `mcsctl` 完成；`allowInGameRegister` 不再用于游戏内自助注册。
- 运行目标保持 Minecraft 1.21.1 / NeoForge 21.1.266 / Java 21。

### 构建

- 产物：`build/libs/mcsgate-0.3.2.jar`。
- 当前网络环境使用 `gradle/mirrors.init.gradle` 将 NeoForged Maven 重定向到
  `neoforged.forgecdn.net`、Maven Central 重定向到阿里云镜像、Gradle Plugin Portal
  重定向到阿里云 gradle-plugin。
