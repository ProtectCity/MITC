package com.mitc.engine;

import com.mitc.Mitc;
import com.mitc.config.MitcConfig;
import com.mitc.core.MitcEvents;
import com.mitc.core.MitcSim;
import com.mitc.core.MitcState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * 行星发动机控制器方块实体。
 *
 * <p>发动机的物理结构由玩家自行搭建，本模组<b>不做任何布局校验</b>：控制器放置后即自动登记为
 * 一台 T1 实例（{@code online = true}，结构永远视为完整），随后是否计入在线只取决于 CC 控制态
 * （{@code NONE/ACTIVE/FROZEN/FAULT}，见 {@link EngineControl}）。拆掉控制器 → 实例离线并清会话；
 * 同位置重放 → 重新关联到原实例；实例爆炸后进入 {@code BROKEN}，需拆掉控制器重放才重建。</p>
 */
public class EngineControllerBlockEntity extends BlockEntity {
    /** 未登记（刚放下，等待首个 tick 登记）。 */
    public static final int STATUS_UNREGISTERED = 0;
    /** 已登记为在线实例。 */
    public static final int STATUS_FORMED = 2;
    /** 实例已爆炸停机，等待拆除控制器。 */
    public static final int STATUS_BROKEN = 3;

    private int status = STATUS_UNREGISTERED;
    private int instanceId = -1;
    private int tickTimer;
    /** CC 外设对象（延迟创建；未安装 CC 时不会实例化，类型故意保持 Object 以免硬依赖 CC 类）。 */
    private Object ccPeripheral;

    public EngineControllerBlockEntity(BlockPos pos, BlockState state) {
        super(MitcBlocks.ENGINE_CONTROLLER_BE.get(), pos, state);
    }

    // ------------------------------------------------------------------ CC peripheral bridge

    /** 供 CC 能力注册调用：返回 planetary_engine 外设实例（每个控制器一个）。 */
    public Object getCcPeripheral() {
        if (ccPeripheral == null) {
            ccPeripheral = new com.mitc.compat.cc.EnginePeripheral(this);
        }
        return ccPeripheral;
    }

    /** CC 电脑 attach 到本控制器时调用：标记外设已连接并记录电脑坐标/维度（用于冻结判断）。 */
    public void onPeripheralAttached(Object peripheral, BlockPos computerPos, net.minecraft.resources.ResourceLocation computerDimension) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        MitcState state = MitcEvents.getState(serverLevel.getServer());
        EngineInstance inst = state.findInstance(serverLevel.dimension(), worldPosition);
        if (inst == null) {
            return;
        }
        inst.peripheralLinked = true;
        inst.peripheralAttached = true;
        boolean changed = false;
        if (computerPos != null && !computerPos.equals(inst.computerPos)) {
            inst.computerPos = computerPos.immutable();
            changed = true;
        }
        if (computerDimension != null && !computerDimension.equals(inst.computerDimension)) {
            inst.computerDimension = computerDimension;
            changed = true;
        }
        if (changed) {
            state.setDirty();
            Mitc.LOGGER.info("[MITC] [engine] instance #{} linked to computer at {} ({})",
                    inst.id, inst.computerPos == null ? "?" : inst.computerPos.toShortString(), inst.computerDimension);
        }
    }

    /** CC 电脑 detach 时调用：最后一个电脑离开则标记外设已断开（tickServer 在区块已加载时判 PERIPHERAL_LOST）。 */
    public void onPeripheralDetached(Object peripheral, boolean anyRemaining) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        MitcState state = MitcEvents.getState(serverLevel.getServer());
        EngineInstance inst = state.findInstance(serverLevel.dimension(), worldPosition);
        if (inst != null) {
            inst.peripheralAttached = anyRemaining;
        }
    }

    @Override
    public void setRemoved() {
        if (ccPeripheral instanceof PeripheralBridge bridge) {
            bridge.onControllerUnloaded();
        }
        super.setRemoved();
    }

    // ------------------------------------------------------------------ persistence

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("status", status);
        tag.putInt("instance_id", instanceId);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        status = tag.getInt("status");
        if (status == 1) {
            // 旧版本 ASSEMBLING 存档：按未登记处理，读取后自动登记
            status = STATUS_UNREGISTERED;
        }
        instanceId = tag.getInt("instance_id");
        tickTimer = 5;
    }

    // ------------------------------------------------------------------ tick

    public void serverTick() {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (++tickTimer < 10) {
            return;
        }
        tickTimer = 0;

        MitcState state = MitcEvents.getState(serverLevel.getServer());
        EngineInstance inst = state.findInstance(serverLevel.dimension(), worldPosition);

        // 爆炸停机：只广播一次，等玩家拆掉控制器重放
        if (inst != null && inst.exploded) {
            if (status != STATUS_BROKEN) {
                status = STATUS_BROKEN;
                instanceId = inst.id;
                setFormed(serverLevel, false);
                state.setDirty();
                broadcast(serverLevel, "§4[MITC]§r 行星发动机（实例 #" + inst.id + "）因过载爆炸，已停机！");
            }
            return;
        }
        if (status == STATUS_BROKEN) {
            // 爆炸残骸已被清掉（实例被移除）→ 回到未登记，允许重新登记
            status = STATUS_UNREGISTERED;
        }

        // 结构校验（按模板表：边长 7/9/11/13/15，高度=边长；io 位可换 i/o 口或工业铁块；推进器任意合并状态均算）
        int tier = EngineStructureCheck.matchTier(serverLevel, worldPosition);
        if (tier < 0) {
            // 模板跨区块且相邻区块尚未加载：本轮跳过，保持现有状态
            return;
        }
        boolean valid = tier > 0;

        // 结构等级变化（如日后扩建成更高等级）：按新等级重建实例
        if (inst != null && valid && inst.tier != tier) {
            state.removeInstance(inst.id);
            inst = null;
            status = STATUS_UNREGISTERED;
            state.setDirty();
        }

        if (inst == null) {
            if (!valid) {
                if (status != STATUS_UNREGISTERED) {
                    status = STATUS_UNREGISTERED;
                    setFormed(serverLevel, false);
                    setChanged();
                }
                return;
            }
            inst = state.addInstance(tier, serverLevel.dimension(), worldPosition);
            inst.online = true;
            EngineControl.clearSession(state, inst, "structure formed");
            instanceId = inst.id;
            status = STATUS_FORMED;
            setFormed(serverLevel, true);
            state.setDirty();
            broadcast(serverLevel, String.format(
                    "§b[MITC]§r 行星发动机结构校验通过（T%d），已登记（实例 #%d）；当前未受控，接入 CC 程序并握手后才计入在线（受控后 speed_stable +%.1f，drive +%.1f）",
                    tier, inst.id, tierValue(MitcConfig.TIER_STABLE, tier), tierValue(MitcConfig.TIER_DRIVE, tier)));
            return;
        }

        if (!valid) {
            if (inst.online) {
                inst.online = false;
                EngineControl.clearSession(state, inst, "structure broken");
                state.setDirty();
                broadcast(serverLevel, "§c[MITC]§r 行星发动机结构不完整（缺块或被改动），引擎已离线（实例 #"
                        + inst.id + "）；恢复结构后自动重新登记");
            }
            if (status != STATUS_UNREGISTERED) {
                status = STATUS_UNREGISTERED;
                setFormed(serverLevel, false);
                setChanged();
            }
            return;
        }

        // 结构有效：读档 / 同位置重放 / 结构恢复
        if (status != STATUS_FORMED || instanceId != inst.id) {
            status = STATUS_FORMED;
            instanceId = inst.id;
            setFormed(serverLevel, true);
            setChanged();
        }
        if (!inst.online) {
            inst.online = true;
            EngineControl.clearSession(state, inst, "structure restored");
            state.setDirty();
            broadcast(serverLevel, "§b[MITC]§r 行星发动机结构恢复完整，重新登记（实例 #" + inst.id
                    + "，T1）；尚无控制会话，需 CC 程序握手后才计入在线");
        }
    }

    private static double tierValue(net.neoforged.neoforge.common.ModConfigSpec.DoubleValue[] arr, int tier) {
        return tier >= 1 && tier <= arr.length ? arr[tier - 1].get() : 0.0;
    }

    // ------------------------------------------------------------------ events

    /** 控制器方块被拆除/替换时调用：离线实例保留（含过载标记），已爆炸实例直接销号。 */
    public void onControllerRemoved() {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        MitcState state = MitcEvents.getState(serverLevel.getServer());
        EngineInstance inst = state.findInstance(serverLevel.dimension(), worldPosition);
        if (inst == null) {
            return;
        }
        if (inst.exploded) {
            state.removeInstance(inst.id);
        } else {
            inst.online = false;
            EngineControl.clearSession(state, inst, "controller removed");
        }
        state.setDirty();
    }

    /** 右键提示：实例号、控制态、过载标记与当前全网输出。 */
    public void sendStatus(Player player) {
        if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer sp)) {
            return;
        }
        MitcState state = MitcEvents.getState(serverLevel.getServer());
        sp.sendSystemMessage(Component.literal("§6[MITC]§r 行星发动机控制器 @ "
                + worldPosition.getX() + ", " + worldPosition.getY() + ", " + worldPosition.getZ()));
        EngineInstance inst = state.findInstance(serverLevel.dimension(), worldPosition);
        if (inst == null) {
            sp.sendSystemMessage(Component.literal(" 状态：§7未成形/未登记§r（需按 T1 结构模板（7×7×7）搭好结构，校验通过后自动登记为 T1 实例）"));
            return;
        }
        if (inst.exploded) {
            sp.sendSystemMessage(Component.literal(" 状态：§4已爆炸停机§r（拆掉控制器并重新放置可重建为新实例）"));
            return;
        }
        StringBuilder sb = new StringBuilder(" 状态：§a已登记§r（实例 #").append(inst.id).append("，T").append(inst.tier)
                .append("，控制态：").append(inst.controlState.label());
        if (inst.controlState == EngineControlState.FAULT && !inst.faultCode.isEmpty()) {
            sb.append("/").append(inst.faultCode);
        }
        sb.append("）");
        if (inst.controlState == EngineControlState.NONE) {
            sb.append(" §7[需 CC 程序握手，当前不计在线]§r");
        } else if (inst.controlState == EngineControlState.FAULT) {
            sb.append(" §c[已退出在线，需重新握手]§r");
        }
        if (inst.overloaded) {
            sb.append(" §c过载标记：第 ").append(inst.explosionDay).append(" 日爆炸§r");
        }
        sp.sendSystemMessage(Component.literal(sb.toString()));
        if (inst.isActive()) {
            sp.sendSystemMessage(Component.literal(String.format("  本机贡献：stable +%.1f，drive +%.1f（按当前等级结构模板校验通过）",
                    tierValue(MitcConfig.TIER_STABLE, inst.tier), tierValue(MitcConfig.TIER_DRIVE, inst.tier))));
        }
        sp.sendSystemMessage(Component.literal("  当前全网在线输出：" + MitcSim.engineStable(state) + " stable / " + MitcSim.engineDrive(state) + " drive"));
    }

    // ------------------------------------------------------------------ helpers

    private void setFormed(ServerLevel level, boolean formed) {
        BlockState current = level.getBlockState(worldPosition);
        if (current.getBlock() == MitcBlocks.ENGINE_CONTROLLER.get()
                && current.getValue(EngineControllerBlock.FORMED) != formed) {
            level.setBlock(worldPosition, current.setValue(EngineControllerBlock.FORMED, formed), 3);
        }
    }

    private void broadcast(ServerLevel level, String message) {
        Mitc.LOGGER.info("[MITC] [engine] {} @ {}", message.replaceAll("§.", ""), worldPosition.toShortString());
        Vec3 center = Vec3.atCenterOf(worldPosition);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(center) <= 96.0 * 96.0) {
                player.sendSystemMessage(Component.literal(message));
            }
        }
    }
}
