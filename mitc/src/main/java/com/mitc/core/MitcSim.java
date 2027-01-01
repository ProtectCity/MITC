package com.mitc.core;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.mitc.engine.EngineInstance;
import net.minecraft.util.RandomSource;

/**
 * MITC 核心规则实现（服务端权威，全部为静态纯逻辑，存档仅通过 {@link MitcState}）。
 *
 * <p>对应设计稿 2.4 运动学、2.5 过载与爆炸、2.6 温度方程。运动学采用与原型的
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

    public enum OverloadResult {
        OK,
        WRONG_PHASE,
        ALREADY_USED,
        AFTER_WINDOW,
        ALREADY_REACHED,
        PREDICTED_REACHED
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
     * 推进一个游戏日：move += speed；更新 vspeed/speed；处理氦闪、爆炸、抵达与硬截止。
     * 由 {@link MitcEvents} 在世界日增加时逐日调用。
     */
    public static void settleOneDay(MitcState s, RandomSource random) {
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

        // 1) 氦闪结算
        if (day == flashDay && s.getPhase() == Phase.ESCAPE) {
            double threshold = MitcConfig.M_SURVIVE.get();
            if (s.getMove() >= threshold) {
                s.setSurvivedFlash(true);
                s.setPhase(Phase.WANDER);
                Mitc.LOGGER.info("[MITC] day {}: flash survived, move={} >= M_survive={}",
                        day, fmt(s.getMove()), fmt(threshold));
            } else {
                s.setSurvivedFlash(false);
                s.setPhase(Phase.FAILED);
                s.setFailReason(String.format("氦闪失败：第 %d 日 move=%.1f < M_survive=%.1f",
                        day, s.getMove(), threshold));
                Mitc.LOGGER.warn("[MITC] day {}: flash FAILED, move={} < M_survive={}",
                        day, fmt(s.getMove()), fmt(threshold));
            }
        }

        // 2) 流浪期：过载机爆炸（暂以台账移除代替，后续接入 Mek 裂变堆爆炸）+ 抵达判定
        if (s.getPhase() == Phase.WANDER) {
            for (int i = 0; i < MitcState.TIERS; i++) {
                int boomDay = s.getExplosionDay(i);
                if (boomDay > 0 && day >= boomDay) {
                    int marked = s.getOverloaded(i);
                    int available = s.getEngine(i);
                    int removed = Math.min(marked, available);
                    if (removed > 0) {
                        s.setEngine(i, available - removed);
                        s.addExplodedEngines(removed);
                    }
                    s.setOverloaded(i, 0);
                    s.setExplosionDay(i, 0);
                    Mitc.LOGGER.warn("[MITC] day {}: overloaded T{} engines exploded: {} unit(s) (placeholder, Mek blast hook pending)",
                            day, i + 1, removed);
                }
            }
            // 真实引擎实例：逐台爆炸（占位：只退出结算并标记 exploded，控制器检测后停机，Mek 爆炸后续接入）
            for (EngineInstance inst : s.getInstances()) {
                if (!inst.exploded && inst.overloaded && inst.explosionDay > 0 && day >= inst.explosionDay) {
                    inst.exploded = true;
                    inst.online = false;
                    inst.controlState = com.mitc.engine.EngineControlState.NONE;
                    inst.faultCode = "";
                    inst.graceDeadlineGameTime = 0;
                    s.addExplodedEngines(1);
                    Mitc.LOGGER.warn("[MITC] day {}: overloaded T{} engine instance #{} at {} exploded (placeholder, Mek blast hook pending)",
                            day, inst.tier, inst.id, inst.pos.toShortString());
                }
            }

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

    // ------------------------------------------------------------------ overload

    /** 纯判定：不改状态，供按钮置灰/命令提示使用。 */
    public static OverloadResult checkOverload(MitcState s) {
        if (s.getPhase() != Phase.ESCAPE) {
            return OverloadResult.WRONG_PHASE;
        }
        if (s.isOverloadUsed()) {
            return OverloadResult.ALREADY_USED;
        }
        if (s.getDay() > MitcConfig.OVERLOAD_LAST_DAY.get()) {
            return OverloadResult.AFTER_WINDOW;
        }
        double threshold = MitcConfig.M_SURVIVE.get();
        if (s.getMove() >= threshold) {
            return OverloadResult.ALREADY_REACHED;
        }
        double daysLeft = Math.max(0.0, (MitcConfig.FLASH_DAY.get() - 1) - s.getDay());
        double predicted = s.getMove() + daysLeft * s.getSpeed();
        if (predicted >= threshold) {
            return OverloadResult.PREDICTED_REACHED;
        }
        return OverloadResult.OK;
    }

    /** 按下补救过载：单次，speed ×1.5，给当下在网发动机打标并分配 100..103 爆炸日。 */
    public static OverloadResult tryOverload(MitcState s, RandomSource random) {
        OverloadResult result = checkOverload(s);
        if (result != OverloadResult.OK) {
            return result;
        }
        s.setSpeed(s.getSpeed() * 1.5);
        s.setOverloadUsed(true);
        int first = MitcConfig.EXPLOSION_FIRST_DAY.get();
        int delay = MitcConfig.EXPLOSION_MAX_DELAY.get();
        for (int i = 0; i < MitcState.TIERS; i++) {
            int n = s.getEngine(i);
            s.setOverloaded(i, n);
            s.setExplosionDay(i, n > 0 ? first + random.nextInt(delay + 1) : 0);
        }
        // 按下瞬间在线的真实发动机实例：逐台打标并各自排定爆炸日（新机不继承）
        for (EngineInstance inst : s.getInstances()) {
            if (inst.isActive() && !inst.overloaded) {
                inst.overloaded = true;
                inst.explosionDay = first + random.nextInt(delay + 1);
            }
        }
        s.setDirty();
        Mitc.LOGGER.warn("[MITC] day {}: emergency overload engaged, speed x1.5 -> {}, marked {} engine(s)",
                s.getDay(), fmt(s.getSpeed()), s.totalOverloaded());
        return OverloadResult.OK;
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
