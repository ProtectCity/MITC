package com.mitc.core;

import com.mitc.command.MitcCommands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 游戏总线事件：世界日推进触发逐日结算、注册 /mitc 命令。 */
public final class MitcEvents {
    /** 流浪期锁定的视觉时间：午夜（太阳处于地平线以下，永夜、太阳不再出现）。 */
    public static final long ETERNAL_NIGHT_TIME = 18000L;
    /** 抵达后切回白天时使用的视觉时间（日出后清晨）。 */
    public static final long ARRIVAL_MORNING_TIME = 1000L;

    private MitcEvents() {
    }

    public static MitcState getState(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(MitcState.FACTORY, MitcState.DATA_NAME);
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        MitcState state = getState(server);
        // 控制会话调度：世界级运行，不依赖控制器/电脑区块是否加载（设计 3.4.1）
        com.mitc.engine.EngineControl.tickServer(server, state);
        // 结算日与视觉时间 dayTime 解耦：用 gameTime/24000（永夜锁定 dayTime 后日子照走）
        int worldDay = (int) (overworld.getGameTime() / 24000L);

        if (!state.isInitialized()) {
            // 首次使用（新存档或中途装入已有存档）：以当前世界日对齐，不补结算历史天数
            state.setDay(worldDay);
            state.setInitialized(true);
            state.setDirty();
            com.mitc.Mitc.LOGGER.info("[MITC] state initialised at world day {}", worldDay);
            return;
        }

        if (worldDay > state.getDay()) {
            int steps = Math.min(worldDay - state.getDay(), 64);
            for (int i = 0; i < steps; i++) {
                MitcSim.settleOneDay(state, overworld.getRandom());
            }
            if (state.getDay() < worldDay) {
                // 时间跳变过大（如 /time set）时直接对齐，避免单 tick 长时间结算
                state.setDay(worldDay);
                state.setDirty();
            }
        } else if (worldDay < state.getDay()) {
            // 时间被回拨：仅对齐日计数，不回滚 move/speed
            state.setDay(worldDay);
            state.setDirty();
        }

        // 氦闪演出状态机：第 flash_day 日正午触发；演出结束后才切阶段（WANDER / FAILED）
        FlashDirector.tick(server, state);
        applyWorldClock(overworld, state);
    }

    /** 玩家登录：若氦闪演出正在进行，补发当前阶段（中途加入者也能看到剩余演出）。 */
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FlashDirector.syncTo(player, getState(player.server));
        }
    }

    /**
     * 按阶段处理游戏内昼夜（设计 2.2）：
     * <ul>
     *   <li>流浪期：太阳消失，视觉时间锁定永夜（dayTime 固定在 18000），结算日走 gameTime 不受影响；</li>
     *   <li>抵达：一次性把时间切回清晨（太阳回归），此后恢复自然昼夜。</li>
     * </ul>
     */
    private static void applyWorldClock(ServerLevel overworld, MitcState state) {
        Phase phase = state.getPhase();
        if (phase == Phase.WANDER) {
            if (Math.floorMod(overworld.getDayTime(), 24000L) != ETERNAL_NIGHT_TIME) {
                overworld.setDayTime(ETERNAL_NIGHT_TIME);
            }
        } else if (phase == Phase.ARRIVED && !state.isArrivalClockApplied()) {
            overworld.setDayTime(ARRIVAL_MORNING_TIME);
            state.setArrivalClockApplied(true);
            state.setDirty();
            com.mitc.Mitc.LOGGER.info("[MITC] arrived: sun/day-night cycle restored (dayTime -> {})", ARRIVAL_MORNING_TIME);
        }
    }

    public static void onServerStarted(ServerStartedEvent event) {
        ServerLevel overworld = event.getServer().overworld();
        if (overworld == null) {
            return;
        }
        com.mitc.Mitc.LOGGER.info("[MITC] overworld height active: minY={} height={} maxY={}",
                overworld.getMinBuildHeight(), overworld.getHeight(), overworld.getMaxBuildHeight());
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        MitcCommands.register(event.getDispatcher());
    }
}
