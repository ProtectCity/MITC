#!/usr/bin/env python3
"""手动整文件恢复 options.txt（被「卡 MOJANG」重置时用）。

机制背景：资源重载失败时原版会执行 clearResourcePacksOnError，把 options.txt 整体重置写回
（资源包、键位、视频等全部回默认）。mitcd 0.3.1 起：模组启动前快照整个 options.txt，
watcher 在检测到重载失败且游戏退出后自动把启动前快照整文件覆盖回去；本脚本用于手动查看/恢复。

用法：
  python restore_options.py --list
  python restore_options.py --restore                  # 用 prelaunch.txt（或玩家资源包最多的最新快照）整文件覆盖
  python restore_options.py --restore <快照路径>       # 指定快照整文件覆盖
  python restore_options.py --game-dir <实例目录> ...
"""
import argparse
import json
import time
from pathlib import Path

DEFAULT_DIR = Path(r"K:/.minecraft/versions/MinecraftIsTooCold")


def stats(path: Path):
    """返回 (resourcePacks 总数, 其中 file/ 数, 设置键总数)。"""
    try:
        content = path.read_text(encoding="utf-8", errors="replace")
    except Exception:
        return None
    rp = None
    keys = 0
    for raw in content.split("\n"):
        line = raw.rstrip("\r")
        if ":" in line:
            keys += 1
        if line.startswith("resourcePacks:"):
            try:
                rp = json.loads(line.split(":", 1)[1])
            except Exception:
                rp = []
    if rp is None:
        return None
    return len(rp), sum(1 for p in rp if str(p).startswith("file/")), keys


def candidates(history: Path):
    out = []
    pre = history / "prelaunch.txt"
    if pre.is_file():
        out.append(pre)
    snaps = []
    for p in history.glob("snap-*.txt"):
        snaps.append((p, p.stat().st_mtime))
    snaps.sort(key=lambda t: t[1], reverse=True)
    out.extend(p for p, _ in snaps)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--game-dir", default=str(DEFAULT_DIR))
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--restore", nargs="?", const="auto", default=None)
    args = ap.parse_args()

    game_dir = Path(args.game_dir)
    history = game_dir / "mitcd" / "options-history"
    options = game_dir / "options.txt"

    if args.list or args.restore is None:
        cur = stats(options)
        print("当前 options.txt：", ("user=%d total=%d keys=%d" % (cur[1], cur[0], cur[2])) if cur else "无法解析")
        print("候选快照（%s）：" % history)
        for p in candidates(history):
            st = stats(p)
            label = "prelaunch" if p.name == "prelaunch.txt" else time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(p.stat().st_mtime))
            if st:
                print("  %-32s %-19s user=%2d total=%2d keys=%3d" % (p.name, label, st[1], st[0], st[2]))
            else:
                print("  %-32s %-19s (unparsable)" % (p.name, label))
        if args.restore is None:
            return

    if args.restore == "auto":
        pool = [p for p in candidates(history) if (stats(p) or (0, 0, 0))[1] > 0]
        if not pool:
            print("没有可用的快照")
            return
        pre = history / "prelaunch.txt"
        if pre in pool:
            snap_path = pre
        else:
            pool.sort(key=lambda p: ((stats(p) or (0, 0, 0))[1], p.stat().st_mtime), reverse=True)
            snap_path = pool[0]
    else:
        snap_path = Path(args.restore)

    snap = snap_path.read_bytes()
    cur = options.read_bytes() if options.is_file() else None
    if cur is not None and cur == snap:
        print("当前 options.txt 已与快照一致，无需恢复")
        return
    backup = history / ("manual-backup-%s.txt" % time.strftime("%Y%m%d-%H%M%S"))
    try:
        history.mkdir(parents=True, exist_ok=True)
        if cur is not None:
            backup.write_bytes(cur)
            print("已备份当前 options.txt 到", backup)
    except Exception as e:
        print("备份失败（继续）:", e)
    options.write_bytes(snap)
    st = stats(snap_path)
    print("已整文件恢复 %s -> options.txt（%d 字节，user=%d total=%d keys=%d）" % (
        snap_path.name, len(snap), st[1], st[0], st[2]))


if __name__ == "__main__":
    main()
