#!/usr/bin/env python3
"""手动恢复 options.txt 的资源包选择（被「卡 MOJANG」清空时用）。

机制背景：资源重载失败时原版会执行 clearResourcePacksOnError，把 options.txt 的
resourcePacks 清空并写回。mitcd 守卫会自动快照并（在检测到重载失败后）自动恢复；
本脚本用于手动查看历史快照 / 指定恢复。

用法：
  python restore_options.py --list
  python restore_options.py --restore                # 选玩家资源包最多的最新快照
  python restore_options.py --restore <快照路径>     # 指定快照
  python restore_options.py --game-dir <实例目录> ...
"""
import argparse
import json
import shutil
import time
from pathlib import Path

DEFAULT_DIR = Path(r"K:/.minecraft/versions/MinecraftIsTooCold")


def read_packs(content: str):
    rp = irp = None
    for raw in content.split("\n"):
        line = raw.rstrip("\r")
        if line.startswith("resourcePacks:"):
            rp = json.loads(line.split(":", 1)[1])
        elif line.startswith("incompatibleResourcePacks:"):
            irp = json.loads(line.split(":", 1)[1])
    return rp, irp


def user_count(packs):
    return sum(1 for p in (packs or []) if str(p).startswith("file/"))


def replace_line(content: str, prefix: str, replacement: str) -> str:
    """替换以 prefix 开头的整行，保留原有换行风格。"""
    nl = "\r\n" if "\r\n" in content else "\n"
    parts = content.split(nl)
    done = False
    for i, part in enumerate(parts):
        if not done and part.startswith(prefix):
            parts[i] = replacement
            done = True
    return nl.join(parts)


def snapshots(history_dir: Path):
    files = []
    for p in history_dir.glob("snap-*.txt"):
        try:
            rp, _ = read_packs(p.read_text(encoding="utf-8", errors="replace"))
            files.append((p, p.stat().st_mtime, user_count(rp), len(rp or [])))
        except Exception:
            continue
    files.sort(key=lambda t: t[1], reverse=True)
    return files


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
        print("历史快照（%s）：" % history)
        for p, mt, uc, total in snapshots(history):
            print("  %-32s %s  user=%2d total=%2d" % (p.name, time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(mt)), uc, total))
        cur, _ = read_packs(options.read_text(encoding="utf-8", errors="replace"))
        print("当前 options.txt：user=%d total=%d" % (user_count(cur), len(cur or [])))
        if args.restore is None:
            return

    snap_path = None
    if args.restore == "auto":
        cands = [t for t in snapshots(history) if t[2] > 0]
        if not cands:
            print("没有含玩家资源包的快照")
            return
        snap_path = cands[0][0]
    else:
        snap_path = Path(args.restore)
    snap = snap_path.read_text(encoding="utf-8", errors="replace")
    cur = options.read_text(encoding="utf-8", errors="replace")
    s_rp, s_irp = read_packs(snap)
    c_rp, _ = read_packs(cur)
    if user_count(s_rp) <= user_count(c_rp):
        print("当前玩家资源包数(%d) 已不少于快照(%d)，不恢复" % (user_count(c_rp), user_count(s_rp)))
        return
    backup = history / ("manual-backup-%s.txt" % time.strftime("%Y%m%d-%H%M%S"))
    try:
        backup.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(options, backup)
        print("已备份当前 options 到", backup)
    except Exception as e:
        print("备份失败（继续）:", e)

    s_packs_line = "resourcePacks:" + json.dumps(s_rp, ensure_ascii=False, separators=(",", ":"))
    s_inc_line = "incompatibleResourcePacks:" + json.dumps(list(s_irp or []), ensure_ascii=False, separators=(",", ":"))
    new = replace_line(cur, "resourcePacks:", s_packs_line)
    new = replace_line(new, "incompatibleResourcePacks:", s_inc_line)
    options.write_text(new, encoding="utf-8", newline="")
    print("已恢复: user %d -> %d，total %d -> %d（来源 %s）" % (user_count(c_rp), user_count(s_rp), len(c_rp or []), len(s_rp), snap_path))


if __name__ == "__main__":
    main()
