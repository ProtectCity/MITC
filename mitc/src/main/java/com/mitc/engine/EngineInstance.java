package com.mitc.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/**
 * 一台已登记的行星发动机实例（服务端数据，随 {@link com.mitc.core.MitcState} 存档）。
 *
 * <p>实例身份 = (维度, 控制器方块坐标)。同一位置的控制器拆掉后重建会重新关联到同一实例。</p>
 *
 * <p>{@link #online} 只表示结构完整（由控制器方块实体维护）；是否计入结算由
 * {@link #isActive()} 综合结构与 {@link #controlState} 判定（设计 §3.4.1：
 * 受控才并网，区块卸载冻结仍计在线，但冻结期持续消耗离线缓冲内的消耗品，
 * 耗尽即转 {@code FAULT(OFFLINE_BUFFER_EMPTY)} 离线）。控制态与心跳租约不持久化——
 * 服务器重启后一律回到 {@link EngineControlState#NONE}，需程序重新握手；控制指令
 * （供料/推力/冷却/热输出）、电脑坐标与离线缓冲持久化。</p>
 */
public final class EngineInstance {
    /** 实例编号（自增，仅用于命令展示与日志）。 */
    public final int id;
    /** 等级：目前只有 T1（=1）。 */
    public final int tier;
    /** 所在维度。 */
    public final ResourceLocation dimension;
    /** 控制器方块坐标（结构锚点）。 */
    public final BlockPos pos;

    /** 结构当前是否完整（不完整时不计入 speed_stable / vspeed）。 */
    public boolean online;
    /** 离线缓冲：冻结（区块卸载）期间仍计在线、每秒消耗 1 单位消耗品；耗尽即失控离线。 */
    public double offlineBufferTicks;
    /** 离线缓冲容量（tick 数，握手时按配置锁定，容量配置改小不会立刻清空现有缓冲）。 */
    public double offlineBufferCapTicks;

    // ---- CC 控制态（不持久化，读档一律 NONE）----
    /** 当前控制态。 */
    public EngineControlState controlState = EngineControlState.NONE;
    /** 最近一次有效心跳的服务端世界游戏时间（tick，来自主世界 getGameTime）。 */
    public long lastHeartbeatGameTime;
    /** 冻结后区块重新加载的宽限期截止 game time（0 = 未进入宽限期；仅在 FROZEN 时有效）。 */
    public long graceDeadlineGameTime;
    /** 失控原因码（仅 FAULT 时有意义，空串 = 无）。 */
    public String faultCode = "";
    /** 建立会话的 CC 电脑坐标（可空；M2 由 CC 外设回填，用于判断电脑区块是否加载）。 */
    public BlockPos computerPos;
    /** 建立会话的 CC 电脑所在维度（可空；空则按发动机所在维度处理）。 */
    public ResourceLocation computerDimension;
    /** 是否曾有 CC 外设接入过（瞬态，仅用于判断是否启用"外设断开→失控"检查；命令模拟会话保持 false）。 */
    public transient boolean peripheralLinked;
    /** 当前是否有 CC 电脑处于 attach 状态（瞬态；由 CC 外设 attach/detach 维护）。 */
    public transient boolean peripheralAttached;

    // ---- CC 下发的数值指令（仅运行参数，不触碰结算字段）----
    public double supplyTarget = 1.0;
    public double thrustTarget = 1.0;
    public double coolingLevel = 0.0;
    public double heatOutput = 0.0;

    public EngineInstance(int id, int tier, ResourceLocation dimension, BlockPos pos) {
        this.id = id;
        this.tier = tier;
        this.dimension = dimension;
        this.pos = pos.immutable();
    }

    /** 结构完整且处于受控/冻结：计入稳定速度、驱动力与废热。 */
    public boolean isActive() {
        return online && tier >= 1 && tier <= 4 && controlState.isOnline();
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("id", id);
        tag.putInt("tier", tier);
        tag.putString("dimension", dimension.toString());
        tag.putLong("pos", pos.asLong());
        tag.putBoolean("online", online);
        tag.putDouble("offline_buffer_ticks", offlineBufferTicks);
        tag.putDouble("offline_buffer_cap_ticks", offlineBufferCapTicks);
        // 控制态 / 心跳租约 / 故障码故意不存盘：服务器重启后回到 NONE，需重新握手
        if (computerPos != null) {
            tag.putLong("computer_pos", computerPos.asLong());
        }
        if (computerDimension != null) {
            tag.putString("computer_dim", computerDimension.toString());
        }
        tag.putDouble("cmd_supply", supplyTarget);
        tag.putDouble("cmd_thrust", thrustTarget);
        tag.putDouble("cmd_cooling", coolingLevel);
        tag.putDouble("cmd_heat_output", heatOutput);
        return tag;
    }

    public static EngineInstance load(CompoundTag tag) {
        ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
        if (dim == null) {
            dim = ResourceLocation.withDefaultNamespace("overworld");
        }
        EngineInstance inst = new EngineInstance(
                tag.getInt("id"),
                tag.getInt("tier"),
                dim,
                BlockPos.of(tag.getLong("pos")));
        inst.online = tag.getBoolean("online");
        inst.offlineBufferCapTicks = Math.max(0.0, tag.getDouble("offline_buffer_cap_ticks"));
        inst.offlineBufferTicks = Math.max(0.0, tag.getDouble("offline_buffer_ticks"));
        inst.controlState = EngineControlState.NONE;
        inst.faultCode = "";
        if (tag.contains("computer_pos")) {
            inst.computerPos = BlockPos.of(tag.getLong("computer_pos"));
        }
        if (tag.contains("computer_dim")) {
            inst.computerDimension = ResourceLocation.tryParse(tag.getString("computer_dim"));
        }
        inst.supplyTarget = tag.contains("cmd_supply") ? tag.getDouble("cmd_supply") : 1.0;
        inst.thrustTarget = tag.contains("cmd_thrust") ? tag.getDouble("cmd_thrust") : 1.0;
        inst.coolingLevel = tag.contains("cmd_cooling") ? tag.getDouble("cmd_cooling") : 0.0;
        inst.heatOutput = tag.contains("cmd_heat_output") ? tag.getDouble("cmd_heat_output") : 0.0;
        return inst;
    }

    public String controlLabel() {
        if (controlState == EngineControlState.FAULT && !faultCode.isEmpty()) {
            return controlState.label() + "(" + faultCode + ")";
        }
        return controlState.label();
    }

    public String describe() {
        String state;
        if (!online) {
            state = "结构不完整";
        } else {
            state = "结构完整/" + controlLabel();
        }
        return String.format("#%d T%d %s @ %d,%d,%d [%s%s]",
                id, tier, dimension, pos.getX(), pos.getY(), pos.getZ(),
                state,
                offlineBufferCapTicks > 0 ? String.format(" 离线缓冲=%.0f/%.0ft", offlineBufferTicks, offlineBufferCapTicks) : "");
    }
}
