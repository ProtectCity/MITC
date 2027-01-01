#!/usr/bin/env python
r"""判断 Minecraft 启动状态（不需要截图）：读日志 + 进程，告诉你是正常加载、卡住、还是启动失败。

用法（CMD）：
  python K:\MITC\tools\launch_status.py
  python K:\MITC\tools\launch_status.py --log K:\.minecraft\versions\MinecraftIsTooCold\logs\2027-01-01-7.log.gz
  python K:\MITC\tools\launch_status.py --watch        # 每 5 秒刷新一次

判断依据（NeoForge 21.1 / 1.21.1 实际日志标记，按出现顺序）：
  1 ModLauncher running ...             → JVM 起来了，进入 ModLauncher
  2 Found mod file x N / Mod List       → 正在扫描/解析模组；N 是扫到的模组文件数
  3 Launching target 'forgeclient'      → 依赖解析通过，开始启动客户端
  4 Compatibility level set to JAVA_21  → Mixin 子系统初始化
  5 Datafixer Bootstrap                 → 数据修复器；之后进入模组构造（modloading-worker）
  6 Backend library: LWJGL / Reloading  → 进入客户端初始化和资源重载（Mojang 早期窗口一直显示直到这一步结束）
  7 OpenAL initialized + Sound engine   → 声音/纹理创建完成
  8 RealmsAvailability / title_screen   → 已到标题界面（启动成功）
失败信号：
  - "Failed to create mod instance" / "ExceptionInInitializerError" / "ModLoadingException" → 某模组构造失败，FML 进入 broken mod state
  - "Cowardly refusing to send event ... to a broken mod state" → broken state 的下游症状（大量刷屏）
  - 日志停在某阶段不动（进程还在、文件 mtime 长期不更新）→ 卡在该阶段
"""
import argparse
import glob
import gzip
import os
import re
import subprocess
import sys
import time
from datetime import datetime

INSTANCE = r"K:\.minecraft\versions\MinecraftIsTooCold"
LATEST = os.path.join(INSTANCE, "logs", "latest.log")
DEBUG = os.path.join(INSTANCE, "logs", "debug.log")
CRASH_DIR = os.path.join(INSTANCE, "crash-reports")

STAGES = [
    ("JVM/ModLauncher", [r"ModLauncher running"]),
    ("扫描模组", [r"Found mod file"]),
    ("模组列表/依赖解析", [r"Launching target 'forgeclient'", r"Mod List:"]),
    ("Mixin 初始化", [r"Compatibility level set to JAVA_21"]),
    ("Datafixer Bootstrap", [r"Datafixer Bootstrap"]),
    ("客户端初始化/资源重载", [r"Backend library: LWJGL", r"Reloading ResourceManager"]),
    ("声音/纹理完成", [r"OpenAL initialized", r"Sound engine started"]),
    ("标题界面 (启动成功)", [r"ScreenCustomizationLayer registered: title_screen", r"Game took .* seconds to start", r"RealmsAvailability"]),
]

BROKEN_PATTERNS = [
    r"Failed to create mod instance",
    r"ExceptionInInitializerError",
    r"ModLoadingException",
    r"LoadingFailedException",
    r"Cowardly refusing to send event",
]

TS_RE = re.compile(r"^\[[^\]]*?(\d{2}:\d{2}:\d{2})\.\d+\]")


def open_text(path):
    if path.endswith(".gz"):
        return gzip.open(path, "rt", encoding="utf-8", errors="ignore")
    return open(path, "r", encoding="utf-8", errors="ignore")


def read_lines(path):
    with open_text(path) as f:
        return f.read().splitlines()


def parse_ts(line):
    m = TS_RE.match(line)
    if not m:
        return None
    try:
        return datetime.strptime(m.group(1), "%H:%M:%S")
    except ValueError:
        return None


def java_processes():
    pids = []
    for exe in ("java.exe", "javaw.exe"):
        try:
            raw = subprocess.run(["tasklist", "/FI", f"IMAGENAME eq {exe}", "/FO", "CSV", "/NH"],
                                 capture_output=True, timeout=5).stdout or b""
            out = raw.decode("gbk", errors="ignore")
        except Exception:
            continue
        for line in out.splitlines():
            line = line.strip()
            if not line.startswith('"'):
                continue
            parts = [p.strip('"') for p in line.split('","')]
            if len(parts) >= 5:
                pids.append((exe, parts[1], parts[4].replace(",", "").replace(" K", " K")))
    return pids


def analyze(path, live_mtime=None):
    lines = read_lines(path)
    if not lines:
        print(f"日志为空: {path}")
        return
    joined = "\n".join(lines)

    game_dir = None
    m = re.search(r"--gameDir, ([^,\]\" ]+)", lines[0] if lines else "")
    if m:
        game_dir = m.group(1)
    mod_files = len(re.findall(r"Found mod file", joined))
    mods = 0
    mm = re.search(r"Mod List:\s*\n(?:.*\n)*?\s*Name Version \(Mod Id\)\s*\n((?:\s+\S.*\(\S+\)\s*\n)+)", joined)
    if mm:
        mods = len([l for l in mm.group(1).splitlines() if l.strip()])

    start_ts = None
    end_ts = None
    for l in lines:
        t = parse_ts(l)
        if t:
            if start_ts is None:
                start_ts = t
            end_ts = t

    # 每阶段首次出现的位置/时间
    stage_hits = []
    for idx, (name, pats) in enumerate(STAGES):
        pos = -1
        ts = None
        for pat in pats:
            m2 = re.search(pat, joined)
            if m2:
                # 找对应行号
                for i, l in enumerate(lines):
                    if re.search(pat, l):
                        pos = i
                        ts = parse_ts(l)
                        break
                if pos >= 0:
                    break
        stage_hits.append((idx, name, pos, ts))
    reached = [s for s in stage_hits if s[2] >= 0]
    last_stage = reached[-1] if reached else None

    # 失败信号
    broken = []
    for pat in BROKEN_PATTERNS:
        for i, l in enumerate(lines):
            if re.search(pat, l):
                broken.append((pat, i, l.strip()))
                break
    cowardly = sum(1 for l in lines if "Cowardly refusing" in l)

    # 日志文件 mtime（活体时看多久没更新）
    mtime = live_mtime if live_mtime is not None else os.path.getmtime(path)
    now = time.time()
    age = now - mtime
    if start_ts and end_ts:
        # 不能直接比日期；只显示日志里记录的首末时刻
        pass

    procs = java_processes() if live_mtime is not None else []

    print("=" * 72)
    print(f"日志: {path}")
    print(f"gameDir: {game_dir or '?'}")
    print(f"日志首/末时间戳: {start_ts.strftime('%H:%M:%S') if start_ts else '?'} ~ {end_ts.strftime('%H:%M:%S') if end_ts else '?'}"
          f"   尾部新鲜度: {int(age)}s 前更新")
    print(f"扫到模组文件: {mod_files} 个 / Mod List 模组: {mods} 个（正式整合包 440+，仅 4 个说明 gameDir 不是整合包实例）")
    print("阶段:")
    for idx, name, pos, ts in stage_hits:
        mark = "✔" if pos >= 0 else "·"
        ts_s = ts.strftime("%H:%M:%S") if ts else "--:--:--"
        print(f"  {mark} {idx + 1}. {name:<20s} {ts_s if pos >= 0 else ''}")
    if broken:
        print("失败信号:")
        for pat, i, l in broken:
            print(f"  ✘ {l[:150]}")
        if cowardly:
            print(f"    (Cowardly refusing 共 {cowardly} 条)")
    else:
        print("失败信号: 无")

    print("进程:", ", ".join(f"{e}({p},{m})" for e, p, m in procs) if procs else "没有运行中的 java/javaw")

    # 结论
    title_reached = any(s[0] == len(STAGES) - 1 and s[2] >= 0 for s in stage_hits)
    stopped = last_stage[1] if last_stage else "无"
    if live_mtime is not None:
        if broken:
            verdict = "✘ 启动失败（broken mod state / 模组构造报错）——会卡在 Mojang 早期画面，必须修模组"
        elif title_reached:
            verdict = "✔ 已到标题界面 / 正常运行"
        elif not procs:
            verdict = f"✘ 进程不存在：启动中断，最后停在【{stopped}】"
        elif age > 60:
            verdict = f"⚠ 疑似卡住：最后日志停在【{stopped}】已 {int(age)}s 未更新"
        else:
            verdict = f"⏳ 正常加载中：当前【{stopped}】，{int(age)}s 前仍有日志更新"
    else:
        if broken:
            verdict = "✘ 这份历史日志 broken mod state（启动失败，即使后面刷到资源重载/标题也无效）"
        elif title_reached:
            verdict = "✔ 这份历史日志到达标题界面（正常启动）"
        else:
            verdict = f"✘ 这份历史日志未到标题，停在【{stopped}】"
    print("结论:", verdict)

    # 末尾关键行
    tail = [l for l in lines if l.strip()][-6:]
    print("最后几行:")
    for l in tail:
        print("   ", l[:170])
    print("=" * 72)


def summarize(path):
    lines = read_lines(path)
    joined = "\n".join(lines)
    if not lines:
        return None
    m = re.search(r"--gameDir, ([^,\]\" ]+)", lines[0])
    game_dir = m.group(1) if m else "?"
    mod_files = len(re.findall(r"Found mod file", joined))
    broken = any(re.search(p, joined) for p in (r"Failed to create mod instance", r"ExceptionInInitializerError", r"ModLoadingException", r"LoadingFailedException", r"Cowardly refusing"))
    title = ("Sound engine started" in joined) and re.search(r"ScreenCustomizationLayer registered: title_screen|Game took .* seconds to start|RealmsAvailability", joined)
    last = None
    for l in reversed(lines):
        if l.strip():
            last = l.strip()
            break
    if broken:
        verdict = "✘ BROKEN(broken mod state)"
    elif title:
        verdict = "✔ OK(到标题)"
    else:
        verdict = "✘ 未到标题/中断"
    return (os.path.getmtime(path), os.path.basename(path), game_dir, mod_files, verdict, (last or "")[:90])


def print_history(n):
    files = []
    if os.path.exists(LATEST):
        files.append(LATEST)
    files += sorted(glob.glob(os.path.join(INSTANCE, "logs", "2027-*.log.gz")), key=os.path.getmtime, reverse=True)
    print(f"{'时间':<19} {'文件':<26} {'gameDir':<34} {'模组':>4}  结论")
    for f in files[:n]:
        try:
            r = summarize(f)
        except Exception:
            continue
        if not r:
            continue
        mt, name, gd, nf, verdict, last = r
        t = datetime.fromtimestamp(mt).strftime("%m-%d %H:%M:%S")
        print(f"{t:<19} {name:<26} {gd:<34} {nf:>4}  {verdict}")
        if "BROKEN" in verdict or "中断" in verdict:
            print(f"{'':19} 末尾: {last}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log", default=None, help="指定日志文件（支持 .gz 历史日志）")
    ap.add_argument("--watch", action="store_true", help="每 5 秒刷新")
    ap.add_argument("--history", type=int, default=0, help="列出最近 N 次启动的结论")
    args = ap.parse_args()
    if args.history:
        print_history(args.history)
        return
    while True:
        path = args.log or LATEST
        if args.log:
            analyze(path)
        else:
            if os.path.exists(path):
                analyze(path, live_mtime=os.path.getmtime(path))
                # 补充 debug.log 尾部时间
                if os.path.exists(DEBUG):
                    print(f"(debug.log 最后一次写入: {int(time.time() - os.path.getmtime(DEBUG))}s 前)")
            else:
                print("找不到日志:", path)
        if not args.watch:
            break
        time.sleep(5)


if __name__ == "__main__":
    main()
