package com.mitc.engine;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.mitc.core.MitcState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * 发动机 CC 控制会话与区块卸载调度（设计 §3.4.1）。
 *
 * <p>状态机：{@code NONE →(握手) ACTIVE }，{@code ACTIVE →(区块卸载) FROZEN }，
 * {@code FROZEN →(加载后宽限期内收到心跳) ACTIVE }，{@code FROZEN →(宽限期超时 / 离线缓冲耗尽) FAULT }，
 * {@code ACTIVE →(已加载时心跳超时 / 显式停机 / 外设断开) FAULT }，{@code FAULT →(重新握手) ACTIVE }。</p>
 *
 * <p>离线缓冲（{@code [control] offline_buffer_ticks}，默认 12000 tick = 10 游戏分钟）：
 * 握手时按配置锁定容量并加满；受控（ACTIVE）期间每 tick 回复 1 单位；冻结（FROZEN）期间
 * 仍计在线，但每 tick 消耗 1 单位消耗品，耗尽即 {@code FAULT(OFFLINE_BUFFER_EMPTY)} 退出在线。</p>
 *
 * <p>本类不依赖任何 CC 类型：M2 的 CC 外设只需调用 {@link #beginSession} / {@link #heartbeat} /
 * {@link #fail} 即可；{@link #tickServer} 由世界级 tick 钩子驱动，因此发动机/电脑所在区块
 * 未加载时（方块实体不 tick）仍能正确进入 {@link EngineControlState#FROZEN} 并继续计入在线。</p>
 */
public final class EngineControl {
    public static final String FAULT_STOPPED = "STOPPED";
    public static final String FAULT_PERIPHERAL_LOST = "PERIPHERAL_LOST";
    public static final String FAULT_LEASE_EXPIRED = "LEASE_EXPIRED";
    public static final String FAULT_GRACE_EXPIRED = "GRACE_EXPIRED";
    public static final String FAULT_STRUCTURE_BROKEN = "STRUCTURE_BROKEN";
    public static final String FAULT_CONTROLLER_REMOVED = "CONTROLLER_REMOVED";
    public static final String FAULT_OFFLINE_BUFFER_EMPTY = "OFFLINE_BUFFER_EMPTY";

    private EngineControl() {
    }

    /** 握手：建立控制会话并立即续一次心跳，同时按配置锁定并加满离线缓冲。结构不完整时拒绝。 */
    public static boolean beginSession(MitcState state, EngineInstance inst, long gameTime, BlockPos computerPos) {
        if (!inst.online) {
            return false;
        }
        EngineControlState prev = inst.controlState;
        inst.controlState = EngineControlState.ACTIVE;
        inst.lastHeartbeatGameTime = gameTime;
        inst.graceDeadlineGameTime = 0;
        inst.faultCode = "";
        inst.offlineBufferCapTicks = Math.max(1, MitcConfig.ENGINE_OFFLINE_BUFFER_TICKS.get());
        inst.offlineBufferTicks = inst.offlineBufferCapTicks;
        if (computerPos != null) {
            inst.computerPos = computerPos.immutable();
        }
        state.setDirty();
        Mitc.LOGGER.info("[MITC] [engine] instance #{} control {} -> ACTIVE (handshake, computer={}, gameTime={})",
                inst.id, prev, inst.computerPos == null ? "unlinked" : inst.computerPos.toShortString(), gameTime);
        return true;
    }

    /**
     * 心跳：刷新租约。NONE / FAULT 需先握手（本方法返回 false）；FROZEN 状态收到心跳视为区块已恢复，
     * 直接转回 ACTIVE 并清除宽限期。
     */
    public static boolean heartbeat(MitcState state, EngineInstance inst, long gameTime) {
        if (!inst.online) {
            return false;
        }
        EngineControlState prev = inst.controlState;
        if (prev == EngineControlState.NONE || prev == EngineControlState.FAULT) {
            return false;
        }
        inst.controlState = EngineControlState.ACTIVE;
        inst.lastHeartbeatGameTime = gameTime;
        inst.graceDeadlineGameTime = 0;
        inst.faultCode = "";
        state.setDirty();
        if (prev != EngineControlState.ACTIVE) {
            Mitc.LOGGER.info("[MITC] [engine] instance #{} control {} -> ACTIVE (heartbeat recovered, gameTime={})",
                    inst.id, prev, gameTime);
        }
        return true;
    }

    /** 进入失控态（显式停机 / 外设断开 / 租约或宽限期超时）。重复置同一原因时不重复记日志。 */
    public static void fail(MitcState state, EngineInstance inst, String faultCode) {
        String code = faultCode == null ? "" : faultCode;
        if (inst.controlState == EngineControlState.FAULT && inst.faultCode.equals(code)) {
            return;
        }
        EngineControlState prev = inst.controlState;
        inst.controlState = EngineControlState.FAULT;
        inst.graceDeadlineGameTime = 0;
        inst.faultCode = code;
        state.setDirty();
        Mitc.LOGGER.info("[MITC] [engine] instance #{} control {} -> FAULT ({})", inst.id, prev, code);
    }

    /** 结束会话（结构损坏 / 控制器被拆）：回到 NONE，不保留故障码。 */
    public static void clearSession(MitcState state, EngineInstance inst, String logReason) {
        if (inst.controlState == EngineControlState.NONE && inst.faultCode.isEmpty()) {
            return;
        }
        EngineControlState prev = inst.controlState;
        inst.controlState = EngineControlState.NONE;
        inst.graceDeadlineGameTime = 0;
        inst.faultCode = "";
        state.setDirty();
        Mitc.LOGGER.info("[MITC] [engine] instance #{} control {} -> NONE ({})", inst.id, prev, logReason);
    }

    /**
     * 世界级调度：每个服务端 tick 调用（不依赖方块实体是否被加载）。
     * 依据区块加载状态与心跳租约推进 ACTIVE/FROZEN/FAULT 的迁移。
     */
    public static void tickServer(MinecraftServer server, MitcState state) {
        if (state.getInstances().isEmpty()) {
            return;
        }
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        long now = overworld.getGameTime();
        long lease = Math.max(1, MitcConfig.ENGINE_LEASE_TICKS.get());
        long grace = Math.max(0, MitcConfig.ENGINE_GRACE_TICKS.get());

        int bufferCapCfg = Math.max(1, MitcConfig.ENGINE_OFFLINE_BUFFER_TICKS.get());
        for (EngineInstance inst : state.getInstances()) {
            EngineControlState cs = inst.controlState;
            if (cs == EngineControlState.NONE || cs == EngineControlState.FAULT) {
                continue;
            }
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, inst.dimension));
            boolean engineLoaded = level != null && level.isLoaded(inst.pos);
            ServerLevel computerLevel = level;
            if (inst.computerPos != null && inst.computerDimension != null) {
                computerLevel = server.getLevel(ResourceKey.create(Registries.DIMENSION, inst.computerDimension));
            }
            boolean computerLoaded = inst.computerPos == null
                    || (computerLevel != null && computerLevel.isLoaded(inst.computerPos));

            if (!engineLoaded || !computerLoaded) {
                if (cs != EngineControlState.FROZEN) {
                    inst.controlState = EngineControlState.FROZEN;
                    inst.graceDeadlineGameTime = 0;
                    if (inst.offlineBufferCapTicks <= 0.0) {
                        // 兼容旧存档实例：首次进入冻结时按当前配置补上容量（仅此一次，不重置已有进度）
                        inst.offlineBufferCapTicks = bufferCapCfg;
                        inst.offlineBufferTicks = bufferCapCfg;
                    }
                    state.setDirty();
                    Mitc.LOGGER.info("[MITC] [engine] instance #{} control {} -> FROZEN (engineChunkLoaded={}, computerChunkLoaded={}); "
                                    + "lease frozen, still counted online, offline buffer {}/{}",
                            inst.id, cs, engineLoaded, computerLoaded, fmt(inst.offlineBufferTicks), fmt(inst.offlineBufferCapTicks));
                } else if (inst.graceDeadlineGameTime != 0) {
                    // 宽限期内再次卸载：宽限期作废，重新加载后重新计时
                    inst.graceDeadlineGameTime = 0;
                    state.setDirty();
                }
                // 冻结仍计在线，但持续消耗离线缓冲内的消耗品（每 tick 1 单位），耗尽即失控离线
                inst.offlineBufferTicks = Math.max(0.0, inst.offlineBufferTicks - 1.0);
                state.setDirty();
                if (inst.offlineBufferTicks <= 0.0) {
                    fail(state, inst, FAULT_OFFLINE_BUFFER_EMPTY);
                }
                continue;
            }

            if (cs == EngineControlState.FROZEN) {
                // 区块已恢复：重新加载期间按配置回复离线缓冲
                if (inst.offlineBufferCapTicks <= 0.0) {
                    inst.offlineBufferCapTicks = bufferCapCfg;
                }
                if (inst.offlineBufferTicks < inst.offlineBufferCapTicks) {
                    inst.offlineBufferTicks = Math.min(inst.offlineBufferCapTicks, inst.offlineBufferTicks + 1.0);
                    state.setDirty();
                }
                if (inst.graceDeadlineGameTime == 0) {
                    inst.graceDeadlineGameTime = now + grace;
                    state.setDirty();
                    Mitc.LOGGER.info("[MITC] [engine] instance #{} chunks reloaded; grace window {} tick(s), deadline={}",
                            inst.id, grace, inst.graceDeadlineGameTime);
                } else if (now > inst.graceDeadlineGameTime) {
                    fail(state, inst, FAULT_GRACE_EXPIRED);
                }
                continue;
            }

            // ACTIVE 且区块已加载：离线缓冲按 1/tick 回复
            if (inst.offlineBufferCapTicks <= 0.0) {
                inst.offlineBufferCapTicks = bufferCapCfg;
                inst.offlineBufferTicks = inst.offlineBufferCapTicks;
                state.setDirty();
            } else if (inst.offlineBufferTicks < inst.offlineBufferCapTicks) {
                inst.offlineBufferTicks = Math.min(inst.offlineBufferCapTicks, inst.offlineBufferTicks + 1.0);
                state.setDirty();
            }
            // CC 外设断开（电脑关机/重启/拆线）→ 立即失控；否则检查心跳租约
            if (inst.peripheralLinked && !inst.peripheralAttached) {
                fail(state, inst, FAULT_PERIPHERAL_LOST);
                continue;
            }
            if (now - inst.lastHeartbeatGameTime > lease) {
                fail(state, inst, FAULT_LEASE_EXPIRED);
            }
        }
    }

    private static String fmt(double v) {
        return String.format("%.0f", v);
    }
}
