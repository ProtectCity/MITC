package com.mitc.core;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.mitc.net.FlashPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 氦闪演出状态机（服务端权威，设计 2.2 / 计划 B3/B4 服务端部分）。
 *
 * <p>时间轴全部由 {@code overworld.gameTime} 与 {@link MitcState#getFlashStartGameTime()} 推出，
 * 阶段推进逐 tick 检查；每次阶段切换（以及玩家登录时若演出进行中）通过 {@link FlashPayload}
 * 广播当前阶段。存档只存数据（{@link MitcState}），本类无自身状态。</p>
 */
public final class FlashDirector {
    /** 结果编码（同时用于网络包）。 */
    public static final int OUTCOME_NONE = 0;
    public static final int OUTCOME_SURVIVED = 1;
    public static final int OUTCOME_FAILED = 2;

    /** 第 flash_day 日正午（dayTime 模 24000 的 tick 值）。 */
    public static final long NOON_TIME = 6000L;

    private FlashDirector() {
    }

    /** 一个阶段的位置信息：event == null 表示演出时间轴已经走完。 */
    public record Stage(FlashEvent event, int elapsed, int duration) {
    }

    /** 纯计算：给定距演出开始的 tick 数与幸存分支，返回所处阶段。 */
    public static Stage stageAt(long elapsed, boolean survived) {
        int grow = MitcConfig.FLASH_GROW_TICKS.get();
        int peak = MitcConfig.FLASH_PEAK_TICKS.get();
        int tail = survived ? MitcConfig.FLASH_SHRINK_TICKS.get() : MitcConfig.FLASH_WHITE_TICKS.get();
        if (elapsed < grow) {
            return new Stage(FlashEvent.GROWING, (int) elapsed, grow);
        }
        elapsed -= grow;
        if (elapsed < peak) {
            return new Stage(FlashEvent.PEAK, (int) elapsed, peak);
        }
        elapsed -= peak;
        if (elapsed < tail) {
            return new Stage(survived ? FlashEvent.SHRINK : FlashEvent.WHITE_OUT, (int) elapsed, tail);
        }
        return new Stage(null, 0, 0);
    }

    public static int outcome(MitcState s) {
        if (!s.isFlashDecided()) {
            return OUTCOME_NONE;
        }
        return s.isSurvivedFlash() ? OUTCOME_SURVIVED : OUTCOME_FAILED;
    }

    /** 每日结算第 flash_day 日调用：只记录幸存/失败结果，实际阶段切换在正午由 {@link #tick} 执行。 */
    public static void decide(MitcState s, int atDay) {
        double threshold = MitcConfig.M_SURVIVE.get();
        boolean survived = s.getMove() >= threshold;
        s.setFlashDecided(true);
        s.setSurvivedFlash(survived);
        s.setDirty();
        Mitc.LOGGER.info("[MITC] day {}: flash outcome decided: {} (move={} vs M_survive={})",
                atDay, survived ? "SURVIVED" : "FAILED", MitcSim.fmt(s.getMove()), MitcSim.fmt(threshold));
    }

    /** 服务端每 tick 调用（在每日结算与 day 对齐之后）。 */
    public static void tick(MinecraftServer server, MitcState s) {
        ServerLevel ow = server.overworld();
        if (ow == null) {
            return;
        }
        FlashEvent ev = s.getFlashEvent();
        if (ev == FlashEvent.DONE) {
            return;
        }
        if (ev == FlashEvent.IDLE) {
            if (s.getPhase() != Phase.ESCAPE) {
                // 旧存档已处于非逃逸期（如上一版本已结算过氦闪）：不再补演出
                s.setFlashEvent(FlashEvent.DONE);
                s.setDirty();
                return;
            }
            int flashDay = MitcConfig.FLASH_DAY.get();
            if (s.getDay() < flashDay) {
                return;
            }
            if (s.getDay() == flashDay && Math.floorMod(ow.getDayTime(), 24000L) < NOON_TIME) {
                // 第 flash_day 日：等正午（dayTime 到达 6000）才开始演出
                return;
            }
            if (!s.isFlashDecided()) {
                decide(s, s.getDay());
            }
            begin(server, s, s.isSurvivedFlash());
            return;
        }
        long elapsed = Math.max(0L, ow.getGameTime() - s.getFlashStartGameTime());
        Stage st = stageAt(elapsed, s.isSurvivedFlash());
        if (st.event() == null) {
            finish(server, s);
            return;
        }
        if (st.event() != ev) {
            s.setFlashEvent(st.event());
            s.setDirty();
            broadcast(st.event(), outcome(s), st.elapsed(), st.duration());
            Mitc.LOGGER.info("[MITC] flash stage -> {} (elapsed={}t of {}t, outcome={})",
                    st.event().key, st.elapsed(), st.duration(), outcome(s));
        }
    }

    /** 强制（或按判定结果）开始演出：记录起点并广播 GROWING。 */
    public static void begin(MinecraftServer server, MitcState s, boolean survived) {
        ServerLevel ow = server.overworld();
        if (ow == null) {
            return;
        }
        s.setFlashDecided(true);
        s.setSurvivedFlash(survived);
        s.setFlashEvent(FlashEvent.GROWING);
        s.setFlashStartGameTime(ow.getGameTime());
        s.setDirty();
        int grow = MitcConfig.FLASH_GROW_TICKS.get();
        broadcast(FlashEvent.GROWING, outcome(s), 0, grow);
        Mitc.LOGGER.info("[MITC] day {}: flash show begins (outcome={}, move={} vs M_survive={}), grow={}t peak={}t tail={}t",
                s.getDay(), survived ? "SURVIVED" : "FAILED",
                MitcSim.fmt(s.getMove()), MitcSim.fmt(MitcConfig.M_SURVIVE.get()),
                grow, MitcConfig.FLASH_PEAK_TICKS.get(),
                survived ? MitcConfig.FLASH_SHRINK_TICKS.get() : MitcConfig.FLASH_WHITE_TICKS.get());
    }

    /** 演出结束：应用最终阶段（幸存 -> WANDER / 失败 -> FAILED）并广播 DONE。 */
    public static void finish(MinecraftServer server, MitcState s) {
        boolean survived = s.isSurvivedFlash();
        if (survived) {
            s.setPhase(Phase.WANDER);
            Mitc.LOGGER.info("[MITC] day {}: flash survived, phase -> WANDER (sun gone; move={} >= M_survive={})",
                    s.getDay(), MitcSim.fmt(s.getMove()), MitcSim.fmt(MitcConfig.M_SURVIVE.get()));
        } else {
            s.setPhase(Phase.FAILED);
            s.setFailReason(String.format("氦闪失败：第 %d 日 move=%.1f < M_survive=%.1f",
                    s.getDay(), s.getMove(), MitcConfig.M_SURVIVE.get()));
            Mitc.LOGGER.warn("[MITC] day {}: flash FAILED, move={} < M_survive={}",
                    s.getDay(), MitcSim.fmt(s.getMove()), MitcSim.fmt(MitcConfig.M_SURVIVE.get()));
        }
        s.setFlashEvent(FlashEvent.DONE);
        s.setDirty();
        broadcast(FlashEvent.DONE, outcome(s), 0, 0);
    }

    /** 玩家登录时补发当前演出阶段（保证中途加入者也能看到剩余演出）。 */
    public static void syncTo(ServerPlayer player, MitcState s) {
        FlashEvent ev = s.getFlashEvent();
        if (!ev.isPlaying()) {
            return;
        }
        ServerLevel ow = player.server.overworld();
        if (ow == null) {
            return;
        }
        long elapsed = Math.max(0L, ow.getGameTime() - s.getFlashStartGameTime());
        Stage st = stageAt(elapsed, s.isSurvivedFlash());
        if (st.event() == null) {
            return;
        }
        PacketDistributor.sendToPlayer(player,
                new FlashPayload(st.event().id, outcome(s), st.elapsed(), st.duration()));
    }

    private static void broadcast(FlashEvent stage, int outcome, int elapsed, int duration) {
        PacketDistributor.sendToAllPlayers(new FlashPayload(stage.id, outcome, elapsed, duration));
    }

    public static String stageName(FlashEvent ev) {
        return switch (ev) {
            case IDLE -> "未开始";
            case GROWING -> "太阳渐大";
            case PEAK -> "峰值";
            case SHRINK -> "急缩抛射";
            case WHITE_OUT -> "白屏";
            case DONE -> "已结束";
        };
    }
}
