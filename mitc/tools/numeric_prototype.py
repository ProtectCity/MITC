#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Minecraft Is Too Cold —— 数值原型（离线验算）
对应设计稿《核心玩法设计.md》2.4 / 2.5 / 2.6 与第 6 章「待标定 1 / 1b / 1c」。

模型（逐日结算，日 d 结束 -> 进入日 d+1 之前）：
    move   += speed
    vspeed  = a * supply * sum(c_i) - b * max(0, speed - stable)
    stable  = sum(s_i)                       (在线发动机的稳定值贡献之和)
    speed   = max(0, speed + vspeed)

说明：
  * 方程按设计稿字面实现：稳定值是"被动衰减的起点"，而非常速吸引子；
    平衡速度 eq = stable + a*supply*sum(c_i)/b（略高于 stable，文中给出比例）。
  * 补救过载：在 day p (p <= 95) 按下瞬间 speed *= 1.5，并给当时在网的发动机打标；
    第 100–103 日中随机某日（默认 100 + 0..3）打标机爆炸（从网中移除），
    爆炸后 move 继续累积、speed 按稳定值下降被动衰减。
  * 硬性禁用：move >= M_survive 或 move + (99 - day) * speed >= M_survive 时不可按。
  * 氦闪判定：日 99 结算后（进入第 100 日）检查 move >= M_survive。

用法：
    python numeric_prototype.py            # 跑标定流程并打印报告
    python numeric_prototype.py --sweep    # 额外跑参数敏感性
"""

from __future__ import annotations

import argparse
import math
from dataclasses import dataclass, field, replace
from typing import Dict, List, Optional, Tuple

# ----------------------------------------------------------------------------
# 参数（v1 候选值，待与策划确认）
# ----------------------------------------------------------------------------

@dataclass(frozen=True)
class EngineTier:
    name: str
    stable: float   # s_i：单台对 speed_stable 的贡献
    drive: float    # c_i：单台对 vspeed 正项的贡献（× 供料系数 × a）
    fuel: float     # 每日石料当量（仅用于展示量级，原型不做消耗模拟）

ENGINES: Dict[int, EngineTier] = {
    1: EngineTier("T1 行星发动机·原型", 6.0, 0.60, 1.0),
    2: EngineTier("T2 行星发动机·量产", 18.0, 2.40, 3.0),
    3: EngineTier("T3 行星发动机·高推", 50.0, 8.00, 8.0),
    4: EngineTier("T4 行星发动机·重聚变", 140.0, 28.0, 20.0),
}


@dataclass
class Params:
    # 运动学
    a: float = 1.0
    b: float = 0.12
    # capped：drive 正项在达到平衡速度时归零（推荐）；literal：按设计稿字面
    equation: str = "capped"
    # 前 100 日：10 阶段，每阶段 10 天，阶段升温 d_i = d1 * (1 + alpha*(i-1))
    t_base: float = 15.0
    stage_d1: float = 6.0
    stage_alpha: float = 0.15
    # 温度
    k1: float = 0.0          # 由 M_survive 与 T_pre(100, M_survive) 标定后回填
    t_flash_base: float = 0.0
    k2: float = 0.0
    k3: float = 0.0
    t_normal: float = 15.0
    r_approach: float = 0.0   # 制动/接近窗口路程
    t_at_100: float = 22.0    # 目标：达标路径在第 100 日的温度
    t_deep: float = -60.0     # 目标：流浪期最低温
    # 阈值（由标定脚本写入）
    m_survive: float = 0.0
    m_target: float = 0.0


# 建造节奏（日，等级，台数）——"最优"与"次优"两条路径
SCHEDULE_OPTIMAL: List[Tuple[int, int, int]] = [
    (3, 1, 2), (10, 1, 2),
    (18, 2, 2), (28, 2, 2),
    (38, 3, 2), (48, 3, 1),
    (58, 4, 1), (68, 4, 1),
]
SCHEDULE_SUBOPTIMAL: List[Tuple[int, int, int]] = [
    (4, 1, 2), (12, 1, 2),
    (21, 2, 2), (32, 2, 2),
    (43, 3, 2), (54, 3, 1),
    (65, 4, 1), (77, 4, 1),
]


# ----------------------------------------------------------------------------
# 仿真
# ----------------------------------------------------------------------------

@dataclass
class SimResult:
    day: int
    move: float
    speed: float
    vspeed: float
    stable: float
    supply: float
    phase: str
    alive_engines: List[Tuple[int, int]]  # (tier, count)
    overloaded_live: List[Tuple[int, int]]
    survived_flash: Optional[bool] = None
    arrived: bool = False
    failed: bool = False
    arrival_day: Optional[int] = None
    fail_reason: str = ""
    move_day100: float = 0.0
    speed_day100: float = 0.0
    overload_pressed: bool = False


def _engine_totals(engines: List[Tuple[int, int]]) -> Tuple[float, float]:
    stable = sum(ENGINES[t].stable * n for t, n in engines)
    drive = sum(ENGINES[t].drive * n for t, n in engines)
    return stable, drive


def _add_engine(engines: List[Tuple[int, int]], tier: int, n: int) -> None:
    for i, (t, c) in enumerate(engines):
        if t == tier:
            engines[i] = (t, c + n)
            return
    engines.append((tier, n))


def _sub_engine(engines: List[Tuple[int, int]], tier: int, n: int) -> int:
    for i, (t, c) in enumerate(engines):
        if t == tier:
            k = min(c, n)
            engines[i] = (t, c - k)
            if engines[i][1] <= 0:
                engines.pop(i)
            return k
    return 0


def vspeed_of(p: Params, speed: float, stable: float, drive: float, supply: float) -> float:
    """净加速度。capped：正项在目标速度处归零，目标速度 = supply*stable；
    超速部分按 b 被动衰减。literal：设计稿 2.4 字面式。"""
    if p.equation == "literal":
        return p.a * supply * drive - p.b * max(0.0, speed - stable)
    target = supply * stable
    pos = p.a * supply * drive * max(0.0, 1.0 - speed / target) if target > 1e-9 else 0.0
    neg = p.b * max(0.0, speed - target)
    return pos - neg


def simulate(
    params: Params,
    max_day: int = 6000,
    *,
    optimal: bool = True,
    supply_profile: Optional[Dict[int, float]] = None,
    overload_day: Optional[int] = None,
    explosion_day: Optional[int] = None,
    m_survive: Optional[float] = None,
    m_target: Optional[float] = None,
    verbose: bool = False,
) -> SimResult:
    """逐日模拟。supply_profile 以 (起始日 -> 系数) 的阶梯给出，缺省 1.0。"""
    p = params
    m_survive = p.m_survive if m_survive is None else m_survive
    m_target = p.m_target if m_target is None else m_target
    sched = SCHEDULE_OPTIMAL if optimal else SCHEDULE_SUBOPTIMAL

    pending = sorted(sched)
    engines: List[Tuple[int, int]] = []
    overloaded: List[Tuple[int, int]] = []

    day = 0
    move = 0.0
    speed = 0.0
    vspeed = 0.0
    stable = 0.0
    supply = 1.0
    phase = "escape"
    survived_flash: Optional[bool] = None
    explosion_done = False
    overload_pressed = False
    arrival_day: Optional[int] = None
    failed = False
    fail_reason = ""

    def supply_at(d: int) -> float:
        s = 1.0
        if supply_profile:
            for start in sorted(supply_profile):
                if d >= start:
                    s = supply_profile[start]
        return s

    m100 = 0.0
    s100 = 0.0
    last = SimResult(0, 0, 0, 0, 0, 1, phase, list(engines), list(overloaded))

    while day < max_day:
        day += 1
        if day > 1:
            # 日首：新发动机并入、过载按钮、爆炸事件
            for (d, tier, n) in pending:
                if d == day:
                    _add_engine(engines, tier, n)

            if overload_day is not None and day == overload_day and not overload_pressed:
                # 硬性禁用判定（字面规则）
                can_press = (move < m_survive) and (move + (99 - day) * speed < m_survive)
                if can_press and day <= 95:
                    speed *= 1.5
                    overloaded = list(engines)
                    overload_pressed = True
                if verbose:
                    print(f"[day {day}] overload press: allowed={can_press} speed={speed:.2f}")

            if phase == "wander" and not explosion_done and day >= 100:
                boom = min(max(100, explosion_day or 100), 103)
                if day == boom:
                    # 打标机爆炸：打标数量 === 当时在网数量
                    for t, n in overloaded:
                        _sub_engine(engines, t, n)
                    overloaded = []
                    explosion_done = True

        supply = supply_at(day)
        stable, drive = _engine_totals(engines)
        vspeed = vspeed_of(p, speed, stable, drive, supply)

        # 日结算：先按设计稿 move(t+1) = move(t)+speed(t)，再更新 speed
        move += speed
        speed = max(0.0, speed + vspeed)

        if day == 100:
            m100, s100 = move, speed

        # 氦闪判定：日 99 结算后进入第 100 日
        if day == 100 and survived_flash is None:
            if move >= m_survive:
                survived_flash = True
                phase = "wander"
            else:
                survived_flash = False
                failed = True
                fail_reason = f"氦闪失败：day100 move={move:.1f} < M_survive={m_survive:.1f}"

        if phase == "wander" and m_target > 0 and move >= m_target and arrival_day is None:
            arrival_day = day
            phase = "arrived"

        if day >= 5000 and arrival_day is None and not failed:
            failed = True
            fail_reason = f"第 5000 日未达 M_target：move={move:.1f} / {m_target:.1f}"

        last = SimResult(day, move, speed, vspeed, stable, supply, phase,
                         list(engines), list(overloaded), survived_flash,
                         arrival_day is not None, failed, arrival_day, fail_reason,
                         m100, s100, overload_pressed)
        if verbose and (day <= 12 or day % 10 == 0):
            print(f"d{day:4d} move={move:10.1f} speed={speed:8.2f} vs={vspeed:6.2f} stable={stable:6.1f} phase={phase}")

        if failed and survived_flash is False:
            break
        if arrival_day is not None:
            break

    return last


# ----------------------------------------------------------------------------
# 温度
# ----------------------------------------------------------------------------

def stage_increment(p: Params, stage: int) -> float:
    return p.stage_d1 * (1.0 + p.stage_alpha * (stage - 1))


def stage_of_day(day: int) -> int:
    """1..10。第 1–10 日为阶段 1。"""
    return max(1, min(10, (day - 1) // 10 + 1))


def pre_flash_heat(p: Params, day: int) -> float:
    stage = stage_of_day(day)
    return sum(stage_increment(p, i) for i in range(1, stage + 1))


def temperature(p: Params, day: int, move: float) -> float:
    """按 2.6 分段公式给温度（摄氏度）。"""
    if day <= 100:
        return p.t_base + pre_flash_heat(p, day) - p.k1 * move
    if move >= p.m_target:
        return p.t_normal
    boundary = p.m_target - p.r_approach
    if move < boundary:
        return p.t_flash_base - p.k2 * move
    return p.t_normal - p.k3 * (p.m_target - move)


def calibrate(p: Params, m_survive: float, m_target: float, r_approach: float) -> Params:
    """由 T(day=100, move=M_survive)=t_at_100 与 T(boundary)=t_deep 解温度参数。"""
    total_heat = sum(stage_increment(p, i) for i in range(1, 11))
    # 1) k1：让达标路径在第 100 日温度为 t_at_100
    k1 = (p.t_base + total_heat - p.t_at_100) / m_survive
    # 2) 氦闪后：T = T_flash_base - k2*move，在 M_survive 处与上式连续
    #    边界 move = M_target - R 处等于 t_deep
    boundary = m_target - r_approach
    # t_at_100 - k2*(M_survive) ... 直接联立：
    # T_flash_base = t_at_100 + k2*M_survive
    # T_flash_base - k2*(M_target - R) = t_deep
    # => k2 = (t_at_100 - t_deep) / (M_target - R - M_survive)
    denom = m_target - r_approach - m_survive
    if denom <= 0:
        raise ValueError("M_target - R 必须大于 M_survive，否则无法同时连续与达到最低温")
    k2 = (p.t_at_100 - p.t_deep) / denom
    t_flash_base = p.t_at_100 + k2 * m_survive
    # 3) 接近段：T_normal - k3*(M_target - move) 在 boundary 处等于 t_deep
    k3 = (p.t_normal - p.t_deep) / r_approach
    return replace(p, k1=k1, k2=k2, k3=k3, t_flash_base=t_flash_base,
                   r_approach=r_approach, m_survive=m_survive, m_target=m_target)


# ----------------------------------------------------------------------------
# 标定流程
# ----------------------------------------------------------------------------

def calibrate_thresholds(p: Params, verbose: bool = False) -> Params:
    """1) 跑最优路径得到 day100 的 move -> 定 M_survive；2) 定 M_target 使最优抵达≈第 520 日。"""
    # 先给一个很大的 m_survive 避免提前判失败
    r = simulate(p, max_day=520, optimal=True, m_survive=1e18, m_target=0, verbose=False)
    # 重跑到第 100 日取值
    p1 = replace(p, m_survive=1e18)
    # 手动跑到 100 日
    r100 = None
    for d in range(1, 101):
        pass
    # 简化：用 simulate 到 day 101 的中间结果——直接复用一小段模拟
    r100 = _run_until(p1, 100, optimal=True)
    opt_move_100 = r100["move"]
    opt_speed_100 = r100["speed"]
    m_survive = round(opt_move_100 * 0.95 / 100.0) * 100.0  # 向下取整到百，给 5% 余量

    # 目标：最优路径（不靠过载）在 day 520 抵达 -> M_target = 该日 move
    p2 = replace(p, m_survive=m_survive, m_target=0.0)
    target_day = 520
    r520 = _run_until(p2, target_day, optimal=True)
    m_target = round(r520["move"] / 500.0) * 500.0
    return replace(p, m_survive=m_survive, m_target=m_target)


def _run_until(p: Params, until_day: int, *, optimal: bool = True) -> dict:
    """轻量模拟到指定日，返回内部状态。"""
    sched = sorted(SCHEDULE_OPTIMAL if optimal else SCHEDULE_SUBOPTIMAL)
    engines: List[Tuple[int, int]] = []
    move, speed = 0.0, 0.0
    stable = drive = 0.0
    for day in range(1, until_day + 1):
        for (d, tier, n) in sched:
            if d == day:
                _add_engine(engines, tier, n)
        stable, drive = _engine_totals(engines)
        vspeed = vspeed_of(p, speed, stable, drive, 1.0)
        move += speed
        speed = max(0.0, speed + vspeed)
    return {"move": move, "speed": speed, "stable": stable, "drive": drive, "engines": engines}


def report(p: Params) -> None:
    print("=" * 78)
    print("MITC 数值原型 v1（候选标定）")
    print("=" * 78)
    print(f"M_survive = {p.m_survive:,.0f}    M_target = {p.m_target:,.0f}    "
          f"（M_target / M_survive = {p.m_target / p.m_survive:.2f}）")
    print(f"温度：T_base={p.t_base}℃, 10 阶段累计升温={sum(stage_increment(p, i) for i in range(1, 11)):.1f}℃, "
          f"k1={p.k1:.6g}, k2={p.k2:.6g}, k3={p.k3:.6g}, R_approach={p.r_approach:,.0f}")
    print(f"结束温度：T_flash_base={p.t_flash_base:.1f}, T_normal={p.t_normal}, 最低温={p.t_deep}")
    print()

    # 每日档位平衡点
    print("-- 单台/满编平衡速度（supply=1）--")
    for tier, e in ENGINES.items():
        print(f"  {e.name}: 稳定值={e.stable:g}, 初速牵引={e.drive:g}, 时间常数≈{e.stable / e.drive:.1f} 日, "
              f"每日石料当量={e.fuel:g}")
    print()

    # 场景
    scenarios = [
        ("最优·无过载", dict(optimal=True)),
        ("次优·无过载", dict(optimal=False)),
        ("次优·供料0.85", dict(optimal=False, supply_profile={1: 0.85})),
        ("最优·过载日90", dict(optimal=True, overload_day=90)),
        ("次优·过载日80", dict(optimal=False, overload_day=80)),
        ("次优·过载日90", dict(optimal=False, overload_day=90)),
        ("次优·过载日95", dict(optimal=False, overload_day=95)),
        ("次优·供料0.9", dict(optimal=False, supply_profile={1: 0.9})),
        ("次优·供料0.9+过载日80", dict(optimal=False, overload_day=80, supply_profile={1: 0.9})),
        ("最优·供料0.9", dict(optimal=True, supply_profile={1: 0.9})),
    ]
    print(f"{'场景':<24}{'day100 move':>12}{'/M_surv':>9}{'氦闪':>6}{'抵达日':>8}{'过载按下':>8}")
    for name, kw in scenarios:
        r = simulate(p, max_day=6000, **kw)
        ratio = r.move_day100 / p.m_survive if p.m_survive else 0
        alive = "过" if r.survived_flash else "失败"
        print(f"{name:<24}{r.move_day100:>12,.0f}{ratio:>9.3f}{alive:>6}"
              f"{(str(r.arrival_day) if r.arrival_day else '-'):>8}"
              f"{('Y' if r.overload_pressed else '-'):>8}")
    print()

    # 温度抽查：最优路径
    print("-- 最优路径温度抽查 --")
    # 重新逐日跑，记录
    sched = sorted(SCHEDULE_OPTIMAL)
    engines = []
    move = speed = 0.0
    for day in range(1, 601):
        for (d, tier, n) in sched:
            if d == day:
                _add_engine(engines, tier, n)
        stable, drive = _engine_totals(engines)
        vspeed = vspeed_of(p, speed, stable, drive, 1.0)
        move += speed
        speed = max(0.0, speed + vspeed)
        if day in (1, 10, 25, 50, 75, 90, 99, 100, 101, 150, 200, 300, 400, 500):
            print(f"  day {day:4d}  move={move:9,.0f}  speed={speed:8.1f}  T={temperature(p, day, move):7.1f}℃")
    print()

    # 连续性校验
    eps = 1e-6
    boundary = p.m_target - p.r_approach
    t_left = p.t_flash_base - p.k2 * boundary
    t_right = p.t_normal - p.k3 * (p.m_target - boundary)
    t_pre = p.t_base + sum(stage_increment(p, i) for i in range(1, 11)) - p.k1 * p.m_survive
    t_post = p.t_flash_base - p.k2 * p.m_survive
    print("-- 连续性校验 --")
    print(f"  day100 处: 氦闪前公式={t_pre:.3f}℃, 氦闪后公式={t_post:.3f}℃, 差={t_post - t_pre:.6f}")
    print(f"  接近段交界 move={boundary:,.0f}: 左={t_left:.3f}℃, 右={t_right:.3f}℃, 差={t_right - t_left:.6f}")
    print()

    # 过载规则检查
    print("-- 过载按钮判定（最优路径，按当前 speed 外推）--")
    engines = []
    move = speed = 0.0
    for day in range(1, 96):
        for (d, tier, n) in sched:
            if d == day:
                _add_engine(engines, tier, n)
        stable, drive = _engine_totals(engines)
        vspeed = vspeed_of(p, speed, stable, drive, 1.0)
        move += speed
        speed = max(0.0, speed + vspeed)
        if day in (60, 70, 80, 85, 90, 94, 95):
            pred = move + (99 - day) * speed
            print(f"  day {day}: move={move:,.0f}, speed={speed:.1f}, 预测day99={pred:,.0f} "
                  f"({pred / p.m_survive:.2f}×M_survive) -> {'禁用' if pred >= p.m_survive or move >= p.m_survive else '可启用'}")
    print()


def sweep(p: Params) -> None:
    print("-- 敏感性：过载日对次优路径 day100 move 的影响（供料 1.0）--")
    for od in [None, 70, 80, 85, 90, 95]:
        r = simulate(p, max_day=101, optimal=False, overload_day=od)
        print(f"  过载日={str(od):>4}: day100 move={r.move:,.0f} ({r.move / p.m_survive:.3f}×M_survive), "
              f"氦闪={'过' if r.survived_flash else '败'}")
    print()
    print("-- 敏感性：b（衰减系数）对最优路径 day100 move 的影响 --")
    base = simulate(replace(p, m_survive=1e18, m_target=0), max_day=100, optimal=True, m_survive=1e18)
    for b in [0.08, 0.10, 0.12, 0.15, 0.20]:
        q = replace(p, b=b, m_survive=1e18, m_target=0)
        r = simulate(q, max_day=100, optimal=True, m_survive=1e18)
        print(f"  b={b:.2f}: day100 move={r.move:,.0f} speed={r.speed:.1f}")
    print()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--sweep", action="store_true")
    ap.add_argument("--days", type=int, default=6000)
    args = ap.parse_args()

    p = Params()
    p = calibrate_thresholds(p)

    # 制动窗口：R_approach 覆盖 100 天路程（以 day100 附近速度估计）
    r100 = _run_until(p, 100, optimal=True)
    r_approach = round(r100["speed"] * 100 / 1000.0) * 1000.0
    p = calibrate(p, p.m_survive, p.m_target, r_approach)
    report(p)
    if args.sweep:
        sweep(p)


if __name__ == "__main__":
    main()
