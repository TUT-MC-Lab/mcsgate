# MCSGate

Minecraft 1.21.1（NeoForge）双端登录认证与管理用 mod（客户端 + 服务端都需要安装）。

## 版本

- Minecraft 1.21.1
- NeoForge 21.1.266
- Java 21
- 当前版本：0.3.3

## 功能

- **进入世界前登录认证**：客户端连接服务器时，在配置阶段弹出 MCSGate 登录界面；账号取自客户端当前登录名（只读显示），玩家只需输入密码。服务端验证通过后才放行进入世界；未注册、封禁、超时或取消都在进入世界前断开。密码错误不限制次数，可以反复重试。
- **验证中可取消**：密码证明在客户端后台线程计算，验证期间界面保持响应；点击取消会立即断开本地连接并通知服务端，不会停在“正在取消登录”。
- **只输密码，不依赖启动器**：任意启动器均可；客户端和服务端都安装 MCSGate 即可。登录界面没有“跳过”按钮。
- **密码不在聊天/网络里明文传输**：服务端下发账号密码哈希的盐、迭代次数和一次性 nonce，客户端用 PBKDF2 派生密钥后提交 HMAC-SHA256 证明。
- **服务端假玩家兼容**：Numen 等模组的服务端假人同伴不经过客户端连接配置阶段，因此不会被要求登录。
- **TCP API（默认 0.0.0.0:25585）**：供外部 bridge / 启动器调用，提供用户管理、登录、运行状态、启动器令牌与清单等命令。
- **启动器支持**：`LauncherManifest` / `LaunchTokens` 的接口保留；玩家登录不依赖启动器令牌。

## 目录结构

```
src/main/java/com/mcsgate/
  McsgateMod.java
  auth/     认证服务、密码哈希（PBKDF2 + challenge-response）、游戏内辅助事件、启动令牌
  net/      连接配置阶段的登录请求/响应 payload 与强制登录任务
  api/      TCP API 服务、会话、命令、启动器清单
  storage/  用户存储
  events/   游戏事件收集
  config/   配置
  client/   进服前 MCSGate 登录界面和客户端网络黏合
src/main/templates/META-INF/neoforge.mods.toml   模板
```

## 构建

需要 JDK 21。

```bash
./gradlew build
```

当前网络环境可加镜像脚本：

```bash
./gradlew build --init-script gradle/mirrors.init.gradle
```

产物在 `build/libs/mcsgate-<version>.jar`。

## 许可

MIT（见 `gradle.properties` 中的 `mod_license`）。

## 更新记录

见 [`CHANGELOG.md`](CHANGELOG.md)。
