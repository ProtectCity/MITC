# MITC Core（NeoForge 1.21.1 MDK 工作区）

`MinecraftIsTooCold`（MITC）整合包的核心模组工作区。

- 模组 ID：`mitc`（包名 `com.mitc`）
- KubeJS 内容命名空间：`mitck`（`assets/mitck`、`data/mitck`、配方 ID `mitck:*`）
- NeoForge：`21.1.268`（与整合包实例 `MinecraftIsTooCold` 一致）
- Gradle：`9.2.1`（wrapper），Java 21
- 构建插件：ModDevGradle `2.0.152`

## 目录结构

```
src/main/java/com/mitc/Mitc.java              主类 @Mod("mitc")
src/main/templates/META-INF/neoforge.mods.toml 元数据模板（占位符由 generateModMetadata 展开）
src/main/resources/assets/mitc/lang/          本模组语言文件
kubejs/                                       与模组配套的 KubeJS 内容（命名空间 mitck，见其中 README）
gradle/mojang-mirror.gradle                   国内网络镜像脚本（Maven 仓库替换 + Mojang 下载重写代理）
```

## 构建

```bat
gradlew.bat build
```

产物在 `build/libs/mitc-<版本>.jar`。本机验证时使用：

```bat
set GRADLE_USER_HOME=K:\MITC\.gradle-work
K:\MITC\tools\gradle-9.2.1\bin\gradle.bat --no-daemon build
```

（首次构建会自动生成 NeoForm 反编译/重编译产物并缓存到 `GRADLE_USER_HOME`，约 6–7 分钟；之后增量构建约 20 秒。）

## 网络镜像说明

本机直连 Mojang 官方下载源与 `maven.neoforged.net` 不稳定，`gradle/mojang-mirror.gradle` 已处理：

| 原始地址 | 使用镜像 |
|---|---|
| `libraries.minecraft.net` | `bmclapi2.bangbang93.com/maven/` |
| `maven.neoforged.net/mojang-meta` | `neoforged.forgecdn.net/mojang-meta/` |
| `maven.neoforged.net/releases` | `neoforged.forgecdn.net/releases/` |
| `piston-meta` / `piston-data` / `launchermeta`（写在版本 JSON 里的 URL） | 启动本地 HTTP 重写代理 `http://127.0.0.1:47821` 转发到 BMCLAPI，并通过 `neoFormRuntime.launcherManifestUrl` 提供给 NFRT |
| Gradle 发行包 | `mirrors.cloud.tencent.com/gradle/` |

若你的网络可直连上述官方地址，删除 `build.gradle` 中的 `apply from: 'gradle/mojang-mirror.gradle'` 一行即可还原官方源。

## 约定

- 服务端权威逻辑、存档、方块实体、客户端界面等 KubeJS 做不到的内容 → 写在本模组 `com.mitc.*`。
- 配方、解锁条件、文案、资源等可热重载内容 → 放 KubeJS，命名空间统一 `mitck`，引用其他模组物品时保持原命名空间。
- 设计文档见 `K:/MITC/design/`（资产内 `MinecraftIsTooCold-核心玩法设计.md` / `设计总览.html`）。
