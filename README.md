# MinecraftIsTooCold（MITC）

《MinecraftIsTooCold》整合包的核心玩法模组与自维护内容仓库。

- 整合包：Minecraft 1.21.1 / NeoForge 21.1.268
- 核心模组：`mitc` —— 服务端时间轴与结算、温度/气候层、行星发动机与 CC 控制接口、端口方块等
- 兼容修复：`mitcc`（MITC Compat）—— MCEF API 替代实现与冲突模组调和
- 调试模组：`mitcd`（`mitc_debug`）—— 面向 AI 的只读调试信息导出（全部 JSON，写 `mitcd/*.json` 与 `/mitcd` 命令）
- 目标与设计见 [`docs/核心玩法设计与开发计划.md`](docs/核心玩法设计与开发计划.md)

## 目录

```
LICENSE      GNU General Public License v3.0（本仓库代码统一 GPL-3.0-only）
README.md    本文件
docs/        设计文档与开发计划
mitc/        核心玩法模组（NeoForge / Gradle 工程，源码）
mitcc/       兼容修复模组（资源、补丁与构建脚本）
mitcd/       调试模组 mitc_debug（称为 mitcd；面向 AI 的只读 JSON 调试导出）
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

## 调试模组 mitcd（mitc_debug）

构建：把 mitc 构建产物放到 `mitcd/libs/mitc-<version>.jar` 并同步 `build.gradle` 中的文件名，然后 `cd mitcd && ./gradlew build`。

游戏内（权限等级 2）命令，输出均为单行 JSON：

| 命令 | 作用 |
|---|---|
| `/mitcd dump [label]` | 写完整快照到 `<gameDir>/mitcd/latest.json` 与 `mitcd/dump-<label\|时间戳>.json` |
| `/mitcd state` / `instances` / `world` / `players` / `climate` / `config` / `mods` / `meta` / `history` / `log` | 对应分段的 JSON |
| `/mitcd log [lines]` | 最近 N 条含 MITC/mitcd 的日志（默认 200，最大 400） |

自动写入：服务器启动写 `boot.json` + `latest.json`；每跨结算日追加 `days.jsonl` 并刷新 `latest.json`；每 100 tick 记录一条内存样本（环形 720 条），随快照的 `history` 段输出。

### 加载期监视进程 mitcd-watch（独立于 MC 的 java 进程，参考 Crash Assistant）

游戏加载阶段 mitcd 模组尚未加载，因此另提供一个独立 java 进程 `mitcd_watch-0.2.0.jar`（纯 JDK，无 MC 依赖）：

- 常驻运行，自动发现 `--gameDir` 匹配的 Minecraft 进程（Windows 下用系统 CIM 查询命令行，作为 ProcessHandle 的回退），增量解析 `logs/latest.log`，并参考 `logs/debug.log` 更新时间判断进展；
- 输出到 `<gameDir>/mitcd/launch/`：
  - `status.json`：实时完整状态（每 1 秒原子覆盖）——verdict（WAITING_FOR_GAME / LAUNCHING / LOADING / STALLED / BROKEN_MOD_STATE / AT_TITLE / IN_WORLD / EXITED_*）、阶段表（9 阶段首次到达时间）、日志进度与卡顿秒数、标记计数（Found mod file / Mod List 条数 / 声音 / 标题等）、异常信号（Failed to create mod instance、ExceptionInInitializerError、ModLoadingException、Cowardly refusing 计数、ERROR 样本、新增 crash-reports）、进程信息（pid、主类、-Xmx/-Xms、CPU、内存）、最近日志尾部、`[MITC]` 行、mods jar 列表等；
  - `events.jsonl`：会话/阶段/结论/broken 事件流；
  - `final-<sessionId>.json` / `final-latest.json`：一次启动结束后的完整报告（含完整错误样本、完整尾部、完整 MITC 日志行）。
- 源码在 `mitcd/watch/src/`；`mitcd/watch/build_watch.bat` 用 JDK 21 javac/jar 构建；部署到实例的 `local/mitcd_watch/`（`start_mitcd_watch.bat` 后台常驻，`stop_mitcd_watch.bat` 按 `watch.lock` 中的 pid 停止）。
- 手动用法：`java -jar mitcd_watch-0.2.0.jar --gameDir <实例目录> [--interval-ms 1000] [--stall-seconds 60] [--duration-seconds 0] [--once] [--no-process-check]`。

## 说明

- `Brainlayers`（`brainlayers`）与 `Brainlayers-Ultra`（`ppbule`）拼豆相关模组**不再内嵌**于 mitc/mitcc，整合包按原版模组 + 附属模组的方式另行安装，本仓库不包含其代码与资源。
- 第三方模组、资源与 jar 的版权归原作者所有，受各自许可证约束，不在本仓库分发。
- 修改 `pack/` 下内容后请同步至整合包实例；`mitc` 内嵌数据包不可含第三方专属资源。
