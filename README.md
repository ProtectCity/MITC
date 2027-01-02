# MinecraftIsTooCold（MITC）

《MinecraftIsTooCold》整合包的核心玩法模组与自维护内容仓库。

- 整合包：Minecraft 1.21.1 / NeoForge 21.1.268
- 核心模组：`mitc` —— 服务端时间轴与结算、氦闪演出（服务端状态机 + 客户端全屏叠加与音效）、温度/气候层、行星发动机与 CC 控制接口（含离线缓冲：区块卸载仍计在线但消耗缓冲消耗品，耗尽即离线）、端口方块、推进器（1/3/5/7 自动拼装多方块 + 推进光效）等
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

美术素材请求与交付（AI-AI 流程，协议见 `K:/MITC/.application/素材处理协议.md`）放在 `K:/MITC/.application/`，不入仓库。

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

### 加载期监视进程 mitcd-watch（内嵌在模组中，参考 Crash Assistant 的伴生进程）

游戏加载阶段 mitc_debug 模组本身可能还没开始构造，因此 watcher 作为**独立 java 进程**运行，但不再需要单独的脚本/部署目录：

- watcher 源码（`mitcd/watch/src/com/mitc/debug/watch/MitcdWatch.java`）通过 `sourceSets.main.java.srcDir 'watch/src'` 一起打进 `mitc_debug` 模组 jar；
- `mitc_debug` 模组构造时（`MitcdWatchLauncher`）用 `java -cp mods/mitc_debug-<ver>.jar com.mitc.debug.watch.MitcdWatch --gameDir <gameDir>` 拉起伴生进程（`-Xms16m -Xmx128m`；stdout/stderr 追加写入 `<gameDir>/mitcd/launch/watch-spawn.out|err` 便于排查；自带 `watch.lock` 单实例锁；游戏退出后写完整报告并 30 秒后自行结束）；
- 伴生进程启动即从头解析 `logs/latest.log`，把模组加载之前已发生的阶段（ModLauncher/扫描模组/依赖解析/Mixin/Datafixer…）补全进会话，然后实时跟进到标题界面/进入世界/退出；进度同时参考 `logs/debug.log` 的更新时间，避免资源重载期间误报卡顿；
- 输出目录 `<gameDir>/mitcd/launch/`：
  - `status.json`：每秒原子覆盖的完整 JSON（verdict 九态：WAITING_FOR_GAME / LAUNCHING / LOADING / STALLED / BROKEN_MOD_STATE / AT_TITLE / IN_WORLD / EXITED_AFTER_TITLE / EXITED_EARLY / EXITED_BROKEN；9 阶段首次到达时间；progress；markers；issues；game_process 的 pid/主类/-Xmx/-Xms/CPU/内存；tail、`[MITC]` 行、mods jar 名单）；
  - `events.jsonl`：会话/阶段/结论/broken 事件流；
  - `final-<sessionId>.json` / `final-latest.json`：启动结束后的完整报告（完整错误样本、完整尾日志、完整 MITC 行）。
### options.txt 守卫（防「卡 MOJANG → options.txt 整体重置」）

卡在 MOJANG 的根因是首轮资源重载失败（`Caught error loading resourcepacks`）：原版会执行 `clearResourcePacksOnError`，把 `options.txt` **整体重置**写回（资源包清空，键位/视频等全部回默认）；重试仍失败就停在 MOJANG。mitcd 0.3.1 起自带守卫：

- 游戏侧 `OptionsGuard`：模组构造阶段（早于 MC 读取 options.txt）把**整个 options.txt** 快照到 `<gameDir>/mitcd/options-history/`（`prelaunch.txt` 最新一份 + 内容变化才追加的 `snap-<时间>.txt`，保留 20 份），日志输出 `[mitcd] options snapshot: user_packs=… total_packs=…`；
- watcher 侧：会话日志出现 `Caught error loading resourcepacks` / `removing all selected resourcepacks` 时，在会话结束后把被重置的现场留档为 `reset-<session>.txt`，再用 `prelaunch.txt` **整文件覆盖回 options.txt**（恢复所有设置），并记 `options_restored` 事件；`status.json` / `final-*.json` 的 `options` 段给出 `reload_error`（含原文行）、`restored`、`restore_note`，`final` 另有 `complete_reload_error_trace`（重载失败栈，便于定位肇事模组/资源包）；
- 手动兜底：`tools/restore_options.py --list` 查看快照、`--restore [快照]` 整文件恢复（默认 `prelaunch.txt`，并先把当前文件备份成 `manual-backup-*.txt`）；
- 现有归档：`K:/MITC/options-backup/`（1915 清空态、1920 恢复资源包态、1935 整文件恢复前/后）。

- 极端情况下（游戏在 mods 扫描阶段就挂死、任何模组都未构造）watcher 不会被拉起，此时可手动运行独立监视：
  `java -cp mods/mitc_debug-<ver>.jar com.mitc.debug.watch.MitcdWatch --gameDir <实例目录>`（参数：`--interval-ms 1000`、`--stall-seconds 60`、`--duration-seconds 0`、`--once`、`--no-process-check`）。

## 说明

- `Brainlayers`（`brainlayers`）与 `Brainlayers-Ultra`（`ppbule`）拼豆相关模组**不再内嵌**于 mitc/mitcc，整合包按原版模组 + 附属模组的方式另行安装，本仓库不包含其代码与资源。
- 第三方模组、资源与 jar 的版权归原作者所有，受各自许可证约束，不在本仓库分发。
- 修改 `pack/` 下内容后请同步至整合包实例；`mitc` 内嵌数据包不可含第三方专属资源。
