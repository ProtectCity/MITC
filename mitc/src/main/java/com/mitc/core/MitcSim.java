package com.mitc.core;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.mitc.engine.EngineInstance;

/**
 * MITC 核心规则实现（服务端权威，全部为静态纯逻辑，存档仅通过 {@link MitcState}）。
 *
 * <p>对应设计稿 2.1 运动学、2.2 时间轴事件、2.3 温度方程。运动学采用与原型的
 * "目标速度归零"修正方程：</p>
 * <pre>
 *   target = supply * stable
 *   vspeed = a * supply * drive * max(0, 1 - speed/target)          (speed &lt; target)
 *          - b * max(0, speed - target)                            (speed &gt; target)
 *   speed' = max(0, speed + vspeed)
 *   move'  = move + speed
 * </pre>
 */
public final class MitcSim {
    private MitcSim() {
    }

    // ------------------------------------------------------------------ engines

    public static double engineStable(MitcState s) {
        double total = 0.0;
        for (int i = 0; i < MitcState.TIERS; i++) {
            total += s.getEngine(i) * MitcConfig.TIER_STABLE[i].get();
        }
        for (EngineInstance inst : s.getInstances()) {
            if (inst.isActive()) {
                total += MitcConfig.TIER_STABLE[inst.tier - 1].get();
            }
        }
        return total;
    }

    public static double engineDrive(MitcState s) {
        double total = 0.0;
        for (int i = 0; i < MitcState.TIERS; i++) {
            total += s.getEngine(i) * MitcConfig.TIER_DRIVE[i].get();
        }
        for (EngineInstance inst : s.getInstances()) {
            if (inst.isActive()) {
                total += MitcConfig.TIER_DRIVE[inst.tier - 1].get();
            }
        }
        return total;
    }

    public static double computeVspeed(double speed, double stable, double drive, double supply) {
        double a = MitcConfig.A.get();
        double b = MitcConfig.B.get();
        double target = supply * stable;
        double positive = 0.0;
        if (target > 1.0e-9) {
            positive = a * supply * drive * Math.max(0.0, 1.0 - speed / target);
        }
        double negative = b * Math.max(0.0, speed - target);
        return positive - negative;
    }

    // ------------------------------------------------------------------ daily settlement

    /**
     * 推进一个游戏日：move += speed；更新 vspeed/speed；处理氦闪判定、抵达与硬截止。
     * 由 {@link MitcEvents} 在世界日增加时逐日调用。
     */
    public static void settleOneDay(MitcState s) {
        s.setDay(s.getDay() + 1);
        int day = s.getDay();

        double stable = engineStable(s);
        double drive = engineDrive(s);
        double vspeed = computeVspeed(s.getSpeed(), stable, drive, s.getSupply());

        s.setMove(s.getMove() + s.getSpeed());
        s.setSpeed(Math.max(0.0, s.getSpeed() + vspeed));
        s.setVspeed(vspeed);
        s.setStable(stable);
        s.setDrive(drive);

        int flashDay = MitcConfig.FLASH_DAY.get();
        int deadline = MitcConfig.DEADLINE_DAY.get();

        // 1) 氦闪判定：第 flash_day 日结算时确定幸存/失败结果（只记录，不改阶段）；
        //    阶段切换（ESCAPE -> WANDER / FAILED）与演出由 FlashDirector 在当天正午执行（设计 2.2 / 计划 B3）
        if (s.getPhase() == Phase.ESCAPE && day >= flashDay && !s.isFlashDecided()) {
            FlashDirector.decide(s, day);
        }

        // 2) 流浪期：抵达判定
        if (s.getPhase() == Phase.WANDER) {
            double target = MitcConfig.M_TARGET.get();
            if (s.getMove() >= target && s.getArrivalDay() < 0) {
                s.setPhase(Phase.ARRIVED);
                s.setArrivalDay(day);
                Mitc.LOGGER.info("[MITC] day {}: arrived at target, move={} >= M_target={}",
                        day, fmt(s.getMove()), fmt(target));
            }
        }

        // 3) 第 5000 日硬截止（抵达日下限 500 由 M_target 标定保证，不做额外锁）
        if (day >= deadline && s.getPhase() != Phase.ARRIVED && s.getPhase() != Phase.FAILED) {
            s.setPhase(Phase.FAILED);
            s.setFailReason(String.format("第 %d 日仍未达 M_target：move=%.1f < %.1f",
                    day, s.getMove(), MitcConfig.M_TARGET.get()));
            Mitc.LOGGER.warn("[MITC] day {}: deadline FAILED, move={} < M_target={}",
                    day, fmt(s.getMove()), fmt(MitcConfig.M_TARGET.get()));
        }

        s.setDirty();
    }

    // ------------------------------------------------------------------ temperature

    /** 阶段升温（第 1–10 日阶段 1，每 10 日一档，共 10 档）。 */
    public static double stageHeat(int day) {
        int stage = Math.max(1, Math.min(10, Math.floorDiv(day - 1, 10) + 1));
        double d1 = MitcConfig.STAGE_D1.get();
        double alpha = MitcConfig.STAGE_ALPHA.get();
        double total = 0.0;
        for (int i = 1; i <= stage; i++) {
            total += d1 * (1.0 + alpha * (i - 1));
        }
        return total;
    }

    /**
     * 按设计 2.6 计算当前环境温度（摄氏度）。
     *
     * <ul>
     *   <li>{@code day ≤ flash_day}：{@code T_base + ΔT_stage(day) − k1·move}（阶段升温 vs 外移降温竞速）。</li>
     *   <li>氦闪后 {@link #ARRIVED}：回到 {@code T_normal}（正常状态）。</li>
     *   <li>流浪期：从氦闪时温度在 {@code cold_descent_days}（默认 10）个游戏日内线性降到最冷底
     *       {@code cold_floor_c}；此后保持底部，直到进入接近走廊（{@code move ≥ M_target − R_approach}）
     *       按 {@code T_normal − k3·(M_target − move)} 回暖。</li>
     * </ul>
     */
    public static double temperature(MitcState s) {
        int day = s.getDay();
        double move = s.getMove();
        int flashDay = MitcConfig.FLASH_DAY.get();
        if (day <= flashDay) {
            return MitcConfig.T_BASE.get() + stageHeat(day) - MitcConfig.K1.get() * move;
        }
        if (s.getPhase() == Phase.ARRIVED) {
            return MitcConfig.T_NORMAL.get();
        }
        // 氦闪时（按当前 move 延续前式）的温度作为降温起点
        double tFlash = MitcConfig.T_BASE.get() + stageHeat(flashDay) - MitcConfig.K1.get() * move;
        double floor = Math.min(MitcConfig.T_COLD_FLOOR.get(), tFlash);
        int descentDays = Math.max(1, MitcConfig.T_COLD_DESCENT_DAYS.get());
        int elapsed = day - flashDay;
        if (elapsed <= descentDays) {
            double f = Math.min(1.0, Math.max(0.0, elapsed / (double) descentDays));
            return tFlash + (floor - tFlash) * f;
        }
        // 最冷底之后：仅接近走廊内按回暖段回升（双热源）
        double target = MitcConfig.M_TARGET.get();
        double warm;
        if (move >= target) {
            warm = MitcConfig.T_NORMAL.get();
        } else if (move >= target - MitcConfig.R_APPROACH.get()) {
            warm = MitcConfig.T_NORMAL.get() - MitcConfig.K3.get() * (target - move);
        } else {
            warm = Double.NEGATIVE_INFINITY;
        }
        return Math.max(floor, warm);
    }

    public static String fmt(double v) {
        return String.format("%,.1f", v);
    }
}
