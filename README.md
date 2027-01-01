# MinecraftIsTooCold（MITC）

《MinecraftIsTooCold》整合包的核心玩法模组与自维护内容仓库。

- 整合包：Minecraft 1.21.1 / NeoForge 21.1.268
- 核心模组：`mitc` —— 服务端时间轴与结算、温度/气候层、行星发动机与 CC 控制接口、端口方块等
- 兼容修复：`mitcc`（MITC Compat）—— MCEF API 替代实现与冲突模组调和
- 目标与设计见 [`docs/核心玩法设计与开发计划.md`](docs/核心玩法设计与开发计划.md)

## 目录

```
LICENSE      GNU General Public License v3.0（本仓库代码统一 GPL-3.0-only）
README.md    本文件
docs/        设计文档与开发计划
mitc/        核心玩法模组（NeoForge / Gradle 工程，源码）
mitcc/       兼容修复模组（资源、补丁与构建脚本）
pack/        整合包自维护覆盖层（KubeJS 数据补丁、config 覆盖等）
```

## 构建 mitc

需要 JDK 21。仓库不重新分发第三方模组的编译期依赖，请将以下文件放入 `mitc/libs/`（从 Modrinth / CurseForge 下载对应版本）：

- `ColdSweat-2.4.5.jar`
- `advancedweather-0.1.5.jar`
- `cc-tweaked-1.21.1-forge-1.123.1.jar`

```bash
cd mitc
./gradlew build        # Windows: gradlew.bat build
```

产物：`mitc/build/libs/mitc-<version>.jar`。若网络无法直连 Mojang / NeoForge 官方源，可保留 `gradle/mojang-mirror.gradle` 镜像脚本；能直连时移除 `build.gradle` 中对应的 `apply from` 行即可。

## 说明

- `Brainlayers`（`brainlayers`）与 `Brainlayers-Ultra`（`ppbule`）拼豆相关模组**不再内嵌**于 mitc/mitcc，整合包按原版模组 + 附属模组的方式另行安装，本仓库不包含其代码与资源。
- 第三方模组、资源与 jar 的版权归原作者所有，受各自许可证约束，不在本仓库分发。
- 修改 `pack/` 下内容后请同步至整合包实例；`mitc` 内嵌数据包不可含第三方专属资源。
