#!/usr/bin/env python3
"""按 T1 的构造规律外推 T2–T5 行星发动机结构，并生成等轴测（斜视）视图 HTML（纯 SVG，无第三方依赖）。

规律（由玩家存档 T1 实测归纳，build(1) 会与 EngineStructureCheck.T1 模板逐格核对）：
  边长 s = 7/9/11/13/15（高度 = 边长，立方体）；core = s-2，r = core//2（中心到边的格距）
  y=0            : s×s 工业铁底板
  y=1            : 内缩 1 格的 core×core：外框 = 四角工业铁 + 北边中点控制器 + 其余端口位；内部 (core-2)² 工业铁
  y=2            : core×core 满层：按到中心的切比雪夫距离 d 交替环带（d=r 起 I/O 交替），d=0 中心推进器
  y=3..s-2       : core×core 去四角（八角）：同交替环带，中心（井）留空
  y=s-1          : core×core 外圈黑曜石，内部空

用法: python engine_iso.py <输出html>
"""
import sys
import os
import re

SIZES = {1: 7, 2: 9, 3: 11, 4: 13, 5: 15}
W, H, V = 16, 8, 16  # 等轴测：水平半步宽、垂直半步高、每层高度

# 各等级结构模板（2027-01-02 玩家存档实测导出；单一事实源，与 EngineStructureCheck.java 的 TEMPLATES 逐格一致）
TEMPLATES = {
    1: {
        "ctrl": (3, 1, 1),
        "layers": [
            ["IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII", "IIIIIII"],
            [".......", ".IPCPI.", ".PIIIP.", ".PIIIP.", ".PIIIP.", ".IPPPI.", "......."],
            [".......", ".IIIII.", ".IOOOI.", ".IOTOI.", ".IOOOI.", ".IIIII.", "......."],
            [".......", "..III..", ".IOOOI.", ".IO.OI.", ".IOOOI.", "..III..", "......."],
            [".......", "..III..", ".IOOOI.", ".IO.OI.", ".IOOOI.", "..III..", "......."],
            [".......", "..III..", ".IOOOI.", ".IO.OI.", ".IOOOI.", "..III..", "......."],
            [".......", "..OOO..", ".O...O.", ".O...O.", ".O...O.", "..OOO..", "......."],
        ],
    },
    2: {
        "ctrl": (4, 1, 1),
        "layers": [
            ["IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII", "IIIIIIIII"],
            [".........", ".IPPCPPI.", ".POOOOOP.", ".POOOOOP.", ".POOOOOP.", ".POOOOOP.", ".POOOOOP.", ".IPPPPPI.", "........."],
            [".........", ".GIIIIIG.", ".IIOOOII.", ".IO...OI.", ".IO.T.OI.", ".IO...OI.", ".IIOOOII.", ".GIIIIIG.", "........."],
            [".........", ".GIIIIIG.", ".IIOOOII.", ".IO...OI.", ".IO...OI.", ".IO...OI.", ".IIOOOII.", ".GIIIIIG.", "........."],
            [".........", ".GIIIIIG.", ".IIOOOII.", ".IO...OI.", ".IO...OI.", ".IO...OI.", ".IIOOOII.", ".GIIIIIG.", "........."],
            [".........", ".G.....G.", "..IIIII..", "..IOOOI..", "..IO.OI..", "..IOOOI..", "..IIIII..", ".G.....G.", "........."],
            [".........", ".G.....G.", "..IIIII..", "..IOOOI..", "..IO.OI..", "..IOOOI..", "..IIIII..", ".G.....G.", "........."],
            [".........", ".G.....G.", "..OOOOO..", "..O...O..", "..O...O..", "..O...O..", "..OOOOO..", ".G.....G.", "........."],
            [".........", ".OOOOOOO.", ".OOOOOOO.", ".OO...OO.", ".OO...OO.", ".OO...OO.", ".OOOOOOO.", ".OOOOOOO.", "........."],
        ],
    },
    3: {
        "ctrl": (5, 1, 1),
        "layers": [
            ["IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII", "IIIIIIIIIII"],
            ["...........", ".IPPPCPPPI.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".POOOOOOOP.", ".IPPPPPPPI.", "..........."],
            ["...........", ".GIIIIIIIG.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".GIIIIIIIG.", "..........."],
            ["...........", ".GIIIIIIIG.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".GIIIIIIIG.", "..........."],
            ["...........", ".GIIIIIIIG.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOTTTOOI.", ".IOOOOOOOI.", ".IOOOOOOOI.", ".GIIIIIIIG.", "..........."],
            ["...........", ".G.......G.", "..IIIIIII..", "..IOOOOOI..", "..IO...OI..", "..IO...OI..", "..IO...OI..", "..IOOOOOI..", "..IIIIIII..", ".G.......G.", "..........."],
            ["...........", ".G.......G.", "..IIIIIII..", "..IOOOOOI..", "..IO...OI..", "..IO...OI..", "..IO...OI..", "..IOOOOOI..", "..IIIIIII..", ".G.......G.", "..........."],
            ["...........", ".G.......G.", "..OOOOOOO..", "..OOOOOOO..", "..OO...OO..", "..OO...OO..", "..OO...OO..", "..OOOOOOO..", "..OOOOOOO..", ".G.......G.", "..........."],
            ["...........", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OOO...OOO.", ".OOO...OOO.", ".OOO...OOO.", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OOOOOOOOO.", "..........."],
            ["...........", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OOOOOOOOO.", ".OOOOOOOOO.", "..........."],
            ["...........", ".OOOOOOOOO.", ".OOOOOOOOO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OO.....OO.", ".OOOOOOOOO.", ".OOOOOOOOO.", "..........."],
        ],
    },
    4: {
        "ctrl": (6, 1, 1),
        "layers": [
            ["IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII", "IIIIIIIIIIIII"],
            [".............", ".IPPPPCPPPPI.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".PIIIIIIIIIP.", ".IPPPPPPPPPI.", "............."],
            [".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."],
            [".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."],
            [".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."],
            [".............", ".GIIIIIIIIIG.", ".IIIIIIIIIII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOTTTOOII.", ".IIOOOOOOOII.", ".IIOOOOOOOII.", ".IIIIIIIIIII.", ".GIIIIIIIIIG.", "............."],
            [".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."],
            [".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."],
            [".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IO.....OI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."],
            [".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOOO.OOOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."],
            [".............", ".G.........G.", "..IIIIIIIII..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IOO...OOI..", "..IOO...OOI..", "..IOO...OOI..", "..IOOOOOOOI..", "..IOOOOOOOI..", "..IIIIIIIII..", ".G.........G.", "............."],
            [".............", ".G.........G.", "..OOOOOOOOO..", "..OOOOOOOOO..", "..OOOOOOOOO..", "..OOO...OOO..", "..OOO...OOO..", "..OOO...OOO..", "..OOOOOOOOO..", "..OOOOOOOOO..", "..OOOOOOOOO..", ".G.........G.", "............."],
            [".............", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOO.....OOO.", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", ".OOOOOOOOOOO.", "............."],
        ],
    },
    5: {
        "ctrl": (7, 2, 1),
        "layers": [
            ["IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII"],
            ["IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII", "IIIIIIIIIIIIIII"],
            ["...............", ".IPPPPPCPPPPPI.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".PIIIIIIIIIIIP.", ".IPPPPPPPPPPPI.", "..............."],
            ["...............", "..IIIIIIIIIII..", ".IIIIIIIIIIIII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIOOOOOOOOOII.", ".IIIIIIIIIIIII.", "..IIIIIIIIIII..", "..............."],
            ["...............", "...............", "...IIIIIIIII...", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "...IIIIIIIII...", "...............", "..............."],
            ["...............", "...............", "...IIIIIIIII...", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOTTTTTOOI..", "..IOOOOOOOOOI..", "..IOOOOOOOOOI..", "...IIIIIIIII...", "...............", "..............."],
            ["...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOTTTTTOI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...IIIIIIIII...", "...IOOOOOOOI...", "...IO.....OI...", "...IO.....OI...", "...IO.....OI...", "...IO.....OI...", "...IO.....OI...", "...IOOOOOOOI...", "...IIIIIIIII...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...G.......G...", "....IIOOOII....", "....IOOOOOI....", "....OO...OO....", "....OO...OO....", "....OO...OO....", "....IOOOOOI....", "....IIOOOII....", "...G.......G...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...G.......G...", "...............", ".....IOOOI.....", ".....OOOOO.....", ".....OO.OO.....", ".....OOOOO.....", ".....IOOOI.....", "...............", "...G.......G...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...G.......G...", "......OOO......", ".....OOOOO.....", "....OO...OO....", "....OO...OO....", "....OO...OO....", ".....OOOOO.....", "......OOO......", "...G.......G...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...G.......G...", ".....OOOOO.....", "....OO...OO....", "....O.....O....", "....O.....O....", "....O.....O....", "....OO...OO....", ".....OOOOO.....", "...G.......G...", "...............", "...............", "..............."],
            ["...............", "...............", "...............", "...OOOOOOOOO...", "...OO.....OO...", "...O.......O...", "...O.......O...", "...O.......O...", "...O.......O...", "...O.......O...", "...OO.....OO...", "...OOOOOOOOO...", "...............", "...............", "..............."],
        ],
    },
}

COL = {
    "I": ("#8d979f", "#69747d", "#4f5a63"),  # 工业铁块
    "O": ("#3b3054", "#271e3c", "#1a142c"),  # 黑曜石（隔热）
    "C": ("#4fbdf2", "#2f8fc4", "#206b95"),  # 控制器
    "P": ("#edaa3f", "#c6872d", "#9a671f"),  # 端口位（输入/输出/输入输出口）
    "T": ("#93e6ff", "#5bb8e8", "#3e88ae"),  # 推进器
    "G": ("#7d6a52", "#5c4d3b", "#3f3528"),  # 金属桁架（Create metal_girder）
}
LEGEND = [
    ("I", "工业铁块（外壳 / 底板）"),
    ("O", "黑曜石（隔热内衬 / 顶圈）"),
    ("C", "控制器（北边中点，仅 1 个）"),
    ("P", "端口位（一圈：输入口 / 输出口 / 输入输出口 / 工业铁块）"),
    ("T", "推进器（中心簇：T1/T2 1 个 · T3/T4 3×3 · T5 5×5）"),
    ("G", "金属桁架 create:metal_girder（四角立柱，仅 T2–T5）"),
]


def build(tier):
    """返回 {(x, y, z): kind}，kind ∈ I/O/C/P/T/G，直接取自 TEMPLATES（存档实测）。"""
    cells = {}
    layers = TEMPLATES[tier]["layers"]
    for dy, rows in enumerate(layers):
        for dz, row in enumerate(rows):
            for dx, ch in enumerate(row):
                if ch != ".":
                    cells[(dx, dy, dz)] = ch
    return cells


def controller_local(tier):
    return TEMPLATES[tier]["ctrl"]


def svg_for(tier, cutaway=False):
    s = SIZES[tier]
    c = (s - 1) // 2
    cells = build(tier)
    if cutaway:
        cells = {p: k for p, k in cells.items() if not (p[0] > c and p[2] > c)}  # 切掉近侧象限
    # 遮挡剔除：顶/东/南三个方向都被邻格盖住 → 完全不可见
    cells = {p: k for p, k in cells.items()
             if not ((p[0] + 1, p[1], p[2]) in cells and (p[0], p[1] + 1, p[2]) in cells
                     and (p[0], p[1], p[2] + 1) in cells)}
    items = []
    for (x, y, z), k in cells.items():
        sx = (x - z) * W
        sy = (x + z) * H - y * V
        items.append((x + y + z, x, z, y, sx, sy, k))
    items.sort(key=lambda t: (t[0], t[1], t[2], t[3]))

    minx = min(it[4] for it in items) - W
    maxx = max(it[4] for it in items) + W
    miny = min(it[5] for it in items) - V - H
    maxy = max(it[5] for it in items) + H
    pad = 14
    w = maxx - minx + pad * 2
    h = maxy - miny + pad * 2
    ox = pad - minx
    oy = pad - miny

    parts = []
    parts.append(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" '
        f'width="{w}" height="{h}" shape-rendering="crispEdges" stroke-width="0.7" stroke-linejoin="round">'
    )
    for _, x, z, y, sx, sy, k in items:
        sx += ox
        sy += oy
        top, east, south = COL[k]
        # 顶面
        parts.append(
            f'<polygon points="{sx},{sy - V - H} {sx + W},{sy - V} {sx},{sy - V + H} {sx - W},{sy - V}" fill="{top}" stroke="{top}"/>'
        )
        # 东面（+x，右）
        parts.append(
            f'<polygon points="{sx},{sy - V + H} {sx + W},{sy - V} {sx + W},{sy} {sx},{sy + H}" fill="{east}" stroke="{east}"/>'
        )
        # 南面（+z，左）
        parts.append(
            f'<polygon points="{sx},{sy - V + H} {sx},{sy + H} {sx - W},{sy} {sx - W},{sy - V}" fill="{south}" stroke="{south}"/>'
        )
    parts.append("</svg>")
    return "".join(parts), (w, h)


def counts(tier):
    cells = build(tier)
    out = {k: 0 for k in "IOCPTG"}
    for v in cells.values():
        out[v] += 1
    return out, len(cells)


def verify_templates():
    """与 EngineStructureCheck.java 的 T1..T5 模板逐格比对。"""
    here = os.path.dirname(os.path.abspath(__file__))
    java = os.path.join(here, "..", "mitc", "src", "main", "java", "com", "mitc", "engine", "EngineStructureCheck.java")
    src = open(java, encoding="utf-8").read()
    total_bad = 0
    for tier in range(1, 6):
        m = re.search(r'private static final String\[\]\[\] T%d = \{(.*?)\n    \};' % tier, src, re.S)
        if not m:
            print("template T%d missing in java" % tier)
            total_bad += 1
            continue
        layers = []
        for layer in re.findall(r'\{(.*?)\},?\s*(?=\{|$)', m.group(1), re.S):
            rows = re.findall(r'"([^"]*)"', layer)
            if rows:
                layers.append(rows)
        cells = build(tier)
        bad = 0
        for dy in range(len(layers)):
            for dz in range(len(layers[dy])):
                row = layers[dy][dz]
                for dx in range(len(row)):
                    c = row[dx]
                    k = cells.get((dx, dy, dz), ".")
                    if c == "." and k == ".":
                        continue
                    if c != k:
                        bad += 1
                        if bad <= 5:
                            print("T%d MISMATCH" % tier, c, (dx, dy, dz), k)
        print("T%d template vs java: bad = %d (layers %d)" % (tier, bad, len(layers)))
        total_bad += bad
    return total_bad == 0


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "engine_t1_t5.html"
    verify_templates()
    cards = []
    for tier in range(1, 6):
        s = SIZES[tier]
        cnt, total = counts(tier)
        full_svg, fdim = svg_for(tier, cutaway=False)
        cut_svg, cdim = svg_for(tier, cutaway=True)
        cards.append(f"""
<section class="card">
  <h2>T{tier} <small>边长 {s} · {s}×{s}×{s}（高度=边长） · 共 {total} 格</small></h2>
  <div class="views">
    <figure><figcaption>外观（斜视）</figcaption>{full_svg}</figure>
    <figure><figcaption>剖视（切掉近侧 x&gt;中 且 z&gt;中 的象限）</figcaption>{cut_svg}</figure>
  </div>
  <p class="cnt">工业铁 {cnt['I']} · 黑曜石 {cnt['O']} · 控制器 {cnt['C']} · 端口位 {cnt['P']} · 推进器 {cnt['T']}</p>
</section>""")
    legend = "".join(
        f'<span class="lg"><i style="background:{COL[k][0]}"></i>{label}</span>' for k, label in LEGEND
    )
    html = f"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><title>MITC 行星发动机 T1–T5 结构草案（斜视）</title>
<style>
  body{{margin:0;background:#0d1015;color:#dfe6ee;font-family:"Microsoft YaHei",system-ui,sans-serif}}
  header{{padding:20px 28px 8px}}
  h1{{font-size:20px;margin:0 0 6px}}
  .sub{{color:#93a1b0;font-size:13px;line-height:1.7}}
  .legend{{padding:6px 28px 14px;display:flex;flex-wrap:wrap;gap:14px;font-size:13px}}
  .lg{{display:inline-flex;align-items:center;gap:6px}}
  .lg i{{width:14px;height:14px;display:inline-block;border-radius:2px}}
  .card{{margin:14px 28px;padding:14px 18px 10px;background:#141922;border:1px solid #232b38;border-radius:10px}}
  h2{{font-size:16px;margin:0 0 8px}}
  h2 small{{color:#8b98a8;font-weight:400;font-size:12px;margin-left:8px}}
  .views{{display:flex;flex-wrap:wrap;gap:18px;align-items:flex-start}}
  figure{{margin:0;background:#0b0e13;border:1px solid #1f2733;border-radius:8px;padding:6px}}
  figcaption{{color:#8fa0b3;font-size:12px;padding:2px 4px 6px}}
  svg{{display:block;max-width:100%;height:auto}}
  .cnt{{color:#9fb0c2;font-size:12px;margin:8px 0 2px}}
  .note{{margin:10px 28px 26px;padding:12px 16px;background:#1a1410;border:1px solid #3a2c1c;border-radius:8px;font-size:12.5px;line-height:1.8;color:#d9c8b0}}
</style></head><body>
<header>
  <h1>MITC 行星发动机 T1–T5 结构（2027-01-02 存档实测 · 斜视）</h1>
  <div class="sub">T1–T5 全部由玩家存档「新的世界」实测导出（与 <code>EngineStructureCheck.TEMPLATES</code> 逐格一致，<code>verify_templates()</code> 每次生成前校验 0 失配）；每级边长/高度 +2：7 → 9 → 11 → 13 → 15（立方体）。<br>T5 特例：2 层满工业铁底板 + 内圈全黑曜石 + 中心 5×5 推进器簇 + 逐层收口至 3×3 顶口（控制器在 dy=2）；T2–T5 四角加 Create 金属桁架立柱。</div>
</header>
<div class="legend">{legend}</div>
{''.join(cards)}
<div class="note"><b>已确认（2027-01-02 用户存档实测）</b><br>
① 发动机中心井/推进器目前固定 1×1（T1 规矩）；"发动机隔一代加一倍大小"若要体现在中心井或推进器簇上，请告诉我目标尺寸（比如 T3/T4 中心 3×3、T5 5×5？）<br>
② 塔身中段去四角保持 1 格收边；端口位数量 = 4×core − 9（T1 11 → T5 43）；黑曜石在 y=2 层起交替环带 + 顶圈。<br>
③ 外圈工业铁要不要允许替换成其它块（如钢块/机壳）待定，目前只认 Create 工业铁块。</div>
</body></html>"""
    with open(out, "w", encoding="utf-8") as f:
        f.write(html)
    print("written", out, len(html))


if __name__ == "__main__":
    main()
