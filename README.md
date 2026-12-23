# MCSGate

Minecraft 1.21.1（NeoForge）服务端侧的登录认证与管理用 mod。

## 版本

- Minecraft 1.21.1
- NeoForge 21.1.266
- Java 21
- 当前版本：0.3.1

## 功能

- **离线模式登录认证**：玩家进服后处于冻结状态，需先用 `/login <密码>` 登录（首次 `/register <密码>`）；超时或错误次数过多会被踢出。
- **未登录保护**：冻结期间禁止伤害、交互、攻击与聊天。
- **TCP API（默认 0.0.0.0:25585）**：供外部 bridge / 启动器调用，提供用户管理、登录、运行状态、启动器令牌与清单等命令。
- **启动器支持**：`LauncherManifest` / `LaunchTokens` 提供启动器所需的令牌与清单接口。

## 目录结构

```
src/main/java/com/mcsgate/
  McsgateMod.java
  auth/     认证服务、事件处理、登录状态、密码哈希、启动令牌
  api/      TCP API 服务、会话、命令、启动器清单
  storage/  用户存储
  events/   游戏事件收集
  config/   配置
  client/   启动器登录（客户端）
src/main/templates/META-INF/neoforge.mods.toml   模板
```

## 构建

需要 JDK 21。

```bash
./gradlew build
```

产物在 `build/libs/mcsgate-<version>.jar`。

## 许可

MIT（见 `gradle.properties` 中的 `mod_license`）。
