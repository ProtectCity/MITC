package com.mitc.core;

import com.mitc.command.MitcCommands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 游戏总线事件：世界日推进触发逐日结算、注册 /mitc 命令。 */
public final class MitcEvents {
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
        int worldDay = (int) (overworld.getDayTime() / 24000L);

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
