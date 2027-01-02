package com.mitc.engine;

import com.mitc.config.MitcConfig;
import com.mitc.core.MitcEvents;
import com.mitc.core.MitcState;
import com.mitc.net.ThrusterPayload;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 行星发动机推进器方块实体：多方块自动拼装 / 缺块降级 / 推进光效。
 *
 * <p><b>拓扑</b>：边长 1 / 3 / 5 / 7 的立方体，几何中心块为控制块（{@code controllerPos == null}），
 * 其余成员块记录 {@code controllerPos = 中心坐标}，并在方块状态里同步 {@code size} 与 {@code controller}。
 * 每个方块实体只保存自己的 {@code controllerPos}（NBT 键 {@code controller}，中心块不写）。</p>
 *
 * <p><b>拼装</b>：放置 / 邻居变化 / 读档后，由中心候选（自己）从 7→5→3 依次检查
 * {@link #canFormCube}，命中就 {@link #formCluster}；已成形结构的中心每 20 tick 校验一次
 * {@link #cubeComplete}，不完整就 {@link #rebuildFromCenter}：先试更大的（可升级），再按当前大小保留，
 * 再试更小的（逐级降级：7→5→3），全不成立时 {@link #disbandCluster} 退回单块。</p>
 *
 * <p><b>缺块处理</b>：成员被拆时邻居/中心被标记重算；中心被拆时 {@link #onBlockRemoved} 立即把成员
 * 释放为单块（各自错峰重试，可在残留块里重新组成小结构）。成员每 20 tick 校验一次
 * {@link #memberValid}（中心一致、尺寸一致、朝向一致）。</p>
 *
 * <p><b>光效</b>：中心块每 10 tick 调 {@link #updateLight}，检查同一维度内距离 ≤
 * {@code [thruster] light_link_distance} 是否存在在线（{@code ACTIVE}/{@code FROZEN}）且
 * {@code thrustTarget > 0} 的发动机实例；有则整结构 {@code active=true} 并每 10 tick 向附近的玩家
 * 发 {@link ThrusterPayload}（keepalive），熄灭时补发一次 {@code active=false}。</p>
 */
public class EngineThrusterBlockEntity extends BlockEntity {
    /** 可拼成的结构边长（从大到小尝试）。 */
    private static final int[] SIZES = {7, 5, 3};
    private static final int VALIDATE_INTERVAL_TICKS = 20;
    private static final int LIGHT_INTERVAL_TICKS = 10;

    /** 所属结构的中心（控制块）坐标；{@code null} = 本块就是中心（控制块）。 */
    @Nullable
    private BlockPos controllerPos;

    /** 需要重算结构连通（放置 / 邻居变化 / 中心变动）。 */
    private boolean updateConnectivity = true;
    /** 读档后先对账一次（存档里的状态与 BE 的 controllerPos 可能因异常卸载而不一致）。 */
    private boolean reconcileOnLoad = true;
    /** 错峰重试时间：被解散的成员不会在同一 tick 一起抢着拼装，避免瞬时算力尖峰。 */
    private long attemptAfterGameTime;

    private int age;
    private int lightTimer;
    /** 推进循环轰鸣的播放节拍。 */
    private int loopSoundTimer;

    public EngineThrusterBlockEntity(BlockPos pos, BlockState state) {
        super(MitcBlocks.ENGINE_THRUSTER_BE.get(), pos, state);
    }

    public boolean isController() {
        return controllerPos == null;
    }

    @Nullable
    public BlockPos getControllerPos() {
        return controllerPos;
    }

    // ------------------------------------------------------------------ persistence

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (controllerPos != null) {
            tag.putLong("controller", controllerPos.asLong());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        controllerPos = tag.contains("controller") ? BlockPos.of(tag.getLong("controller")) : null;
        updateConnectivity = true;
        reconcileOnLoad = true;
        attemptAfterGameTime = 0L;
        age = 0;
        lightTimer = 0;
    }

    // ------------------------------------------------------------------ block callbacks

    void onPlaced() {
        updateConnectivity = true;
        reconcileOnLoad = true;
        attemptAfterGameTime = 0L;
        if (level instanceof ServerLevel sl) {
            pokeNearbyCenters(sl);
        }
    }

    void onNeighborChanged(Level level) {
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        pokeSelfController(sl);
        // 关键：任何推进器的放置/邻居变化都要“戳醒”周围 7 格内的中心候选，
        // 否则补上最后一角时若它不与几何中心相邻（中心收不到 neighborChanged），7³/5³ 就拼不起来。
        pokeNearbyCenters(sl);
    }

    private void pokeSelfController(ServerLevel sl) {
        if (controllerPos != null) {
            if (sl.getBlockEntity(controllerPos) instanceof EngineThrusterBlockEntity ctrl) {
                ctrl.updateConnectivity = true;
                ctrl.attemptAfterGameTime = 0L;
            } else {
                updateConnectivity = true;
                attemptAfterGameTime = 0L;
            }
        } else {
            updateConnectivity = true;
            attemptAfterGameTime = 0L;
        }
    }

    /**
     * 戳醒周围 7 格立方体内的所有推进器方块（错峰 0..9 tick 分散算力）。
     *
     * <p>注意：不能只戳 {@code CONTROLLER=true} 的方块——5×5×5 / 7×7×7 的几何中心块往往先被
     * 一个小结构（例如 3×3×3）占为成员（{@code CONTROLLER=false}、{@code controllerPos != null}），
     * 但它仍是以自己为中心拼更大结构的最佳候选。所以这里所有推进器都要被唤醒，由
     * {@link #refresh} 判断“以自己为中心能否拼出比当前归属更大的完整立方体”。</p>
     */
    private void pokeNearbyCenters(ServerLevel sl) {
        long gameTime = sl.getGameTime();
        for (BlockPos p : cube(worldPosition, 7)) {
            if (!sl.isLoaded(p)) {
                continue;
            }
            if (sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity t) {
                BlockState ts = t.getBlockState();
                if (ts.getBlock() instanceof EngineThrusterBlock) {
                    t.updateConnectivity = true;
                    int delay = p.equals(worldPosition) ? 0 : Math.floorMod(p.hashCode(), 10);
                    t.attemptAfterGameTime = gameTime + delay;
                }
            }
        }
    }

    /**
     * 方块被拆除/替换前调用（此时本块状态仍是旧状态）。
     * 中心被拆：把成员全部释放为单块（错峰重试，可在残留块里重新拼小结构）；成员被拆：通知中心重算。
     */
    void onBlockRemoved(BlockState state) {
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        if (controllerPos == null) {
            int size = state.getValue(EngineThrusterBlock.SIZE);
            Direction facing = state.getValue(EngineThrusterBlock.FACING);
            boolean wasActive = state.getValue(EngineThrusterBlock.ACTIVE);
            if (size > 1) {
                long gameTime = sl.getGameTime();
                for (BlockPos p : cube(worldPosition, size)) {
                    if (p.equals(worldPosition)) {
                        continue;
                    }
                    if (!sl.isLoaded(p)) {
                        continue;
                    }
                    if (sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity m) {
                        // 不在 onRemove 里嵌套 setBlock（此时正处于外层 setBlockState 中）：
                        // 只解除归属并让成员错峰自处理（refresh → 重新拼小结构或退回单块、顺带修正方块状态）
                        m.controllerPos = null;
                        m.age = 0;
                        m.updateConnectivity = true;
                        m.attemptAfterGameTime = gameTime + Math.floorMod(p.hashCode(), 20);
                        m.setChanged();
                    }
                }
            }
            if (wasActive) {
                sendLightPayload(sl, worldPosition, facing, size, false);
            }
        } else if (sl.getBlockEntity(controllerPos) instanceof EngineThrusterBlockEntity ctrl) {
            ctrl.updateConnectivity = true;
            ctrl.attemptAfterGameTime = 0L;
        }
    }

    // ------------------------------------------------------------------ tick

    public static void serverTick(Level level, BlockPos pos, BlockState state, EngineThrusterBlockEntity be) {
        if (!(level instanceof ServerLevel sl)) {
            return;
        }
        if (!(state.getBlock() instanceof EngineThrusterBlock)) {
            return;
        }

        if (be.reconcileOnLoad) {
            be.reconcileOnLoad = false;
            be.refresh(sl, pos, state);
            state = be.getBlockState();
        }
        if (be.updateConnectivity && sl.getGameTime() >= be.attemptAfterGameTime) {
            be.updateConnectivity = false;
            be.refresh(sl, pos, state);
            state = be.getBlockState();
        }
        if (!(state.getBlock() instanceof EngineThrusterBlock)) {
            return;
        }

        if (++be.age >= VALIDATE_INTERVAL_TICKS) {
            be.age = 0;
            if (be.controllerPos == null) {
                int size = state.getValue(EngineThrusterBlock.SIZE);
                if (size > 1 && chunksLoaded(sl, pos, size)
                        && !be.cubeComplete(sl, pos, size, state.getValue(EngineThrusterBlock.FACING))) {
                    be.rebuildFromCenter(sl, pos, state);
                    state = be.getBlockState();
                }
            } else if (sl.isLoaded(be.controllerPos) && !be.memberValid(sl, state)) {
                be.resetToSingle(sl, pos, state, true);
                state = be.getBlockState();
            }
        }
        if (!(state.getBlock() instanceof EngineThrusterBlock)) {
            return;
        }

        if (be.controllerPos == null && ++be.lightTimer >= LIGHT_INTERVAL_TICKS) {
            be.lightTimer = 0;
            be.updateLight(sl, pos, state);
        }
    }

    /**
     * 按当前所在位置重算。
     *
     * <ul>
     *   <li>成员：先校验归属；合法后仍尝试“以自己为中心”拼出比当前所属结构更大的立方体
     *       （几何中心如果是小结构成员，只有这样才能升级到 5×5×5 / 7×7×7）；</li>
     *   <li>中心（{@code controllerPos == null}）：先尝试更大，再按当前大小保持 / 降级 / 解散。</li>
     * </ul>
     */
    private void refresh(ServerLevel sl, BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof EngineThrusterBlock)) {
            return;
        }
        if (controllerPos != null) {
            if (!sl.isLoaded(controllerPos)) {
                // 中心所在区块尚未加载（跨区块多方块读档顺序）：先保持原状，稍后重试，不能误判为损坏
                waitForChunks(sl);
                return;
            }
            if (!memberValid(sl, state)) {
                resetToSingle(sl, pos, state, true);
                return;
            }
        }
        Direction facing = state.getValue(EngineThrusterBlock.FACING);
        int stateSize = state.getValue(EngineThrusterBlock.SIZE);
        boolean stateCtrl = state.getValue(EngineThrusterBlock.CONTROLLER);
        // 自己当前归属的边长：单块 = 1
        int ownSize;
        if (controllerPos != null) {
            ownSize = stateSize;
        } else if (stateCtrl) {
            ownSize = stateSize;
        } else {
            ownSize = 1; // 孤儿成员（中心已被拆、状态未改回）：按单块处理
        }
        // 以自己为中心拼更大的结构（7 → 5 → 3）
        for (int size : SIZES) {
            if (size <= ownSize) {
                continue;
            }
            if (!chunksLoaded(sl, pos, size)) {
                continue;
            }
            if (canFormCube(sl, pos, size, facing)) {
                formCluster(sl, pos, size, facing);
                lightTimer = LIGHT_INTERVAL_TICKS;
                return;
            }
        }
        if (controllerPos == null) {
            // 自己本来就是中心（或孤儿单块）：保持 / 降级 / 解散
            rebuildFromCenter(sl, pos, state);
        }
    }

    /** 区块未加载时挂起重算（20 tick 后重试）；避免跨区块多方块在区块加载顺序下被误拆。 */
    private void waitForChunks(ServerLevel sl) {
        updateConnectivity = true;
        attemptAfterGameTime = sl.getGameTime() + 20L;
    }

    // ------------------------------------------------------------------ topology

    /**
     * 以本块（中心）为锚点重建结构：7 → 5 → 3 依次尝试；当前大小仍完整且没有更大候选时保持原状；
     * 全部不成立则解散本结构并退回单块。
     */
    private void rebuildFromCenter(ServerLevel sl, BlockPos pos, BlockState state) {
        Direction facing = state.getValue(EngineThrusterBlock.FACING);
        // 孤儿成员（中心已被拆、controllerPos 已清空但方块状态还没改回单块）：不把它残留的 SIZE 当作“自己是以此为中心的簇”
        boolean ctrlState = state.getValue(EngineThrusterBlock.CONTROLLER);
        int current = ctrlState ? state.getValue(EngineThrusterBlock.SIZE) : 1;
        boolean currentOk = current > 1 && chunksLoaded(sl, pos, current) && cubeComplete(sl, pos, current, facing);
        for (int size : SIZES) {
            if (currentOk && size <= current) {
                // 当前结构仍完整，且更大的候选都没成 → 保持原样
                lightTimer = LIGHT_INTERVAL_TICKS;
                return;
            }
            if (chunksLoaded(sl, pos, size) && canFormCube(sl, pos, size, facing)) {
                formCluster(sl, pos, size, facing);
                lightTimer = LIGHT_INTERVAL_TICKS;
                return;
            }
        }
        if (currentOk) {
            lightTimer = LIGHT_INTERVAL_TICKS;
            return;
        }
        if (current > 1) {
            disbandCluster(sl, pos, state, false);
        }
        resetToSingle(sl, pos, state, false);
    }

    /** 立方体是否完整：全部是推进器、同一朝向、且都有推进器方块实体（不查归属）。 */
    private boolean cubeComplete(ServerLevel sl, BlockPos center, int size, Direction facing) {
        int r = (size - 1) / 2;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    BlockState s = sl.getBlockState(p);
                    if (!(s.getBlock() instanceof EngineThrusterBlock)) {
                        return false;
                    }
                    if (s.getValue(EngineThrusterBlock.FACING) != facing) {
                        return false;
                    }
                    if (!(sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * 能否以 center 为中心拼成 size³：完整立方体 + 不与其它同级/更高级结构冲突。
     * 已属于本中心的结构（同中心）允许；比候选小的其他结构会被 {@link #formCluster} 先拆掉重组。
     */
    private boolean canFormCube(ServerLevel sl, BlockPos center, int size, Direction facing) {
        int r = (size - 1) / 2;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    BlockState s = sl.getBlockState(p);
                    if (!(s.getBlock() instanceof EngineThrusterBlock)) {
                        return false;
                    }
                    if (s.getValue(EngineThrusterBlock.FACING) != facing) {
                        return false;
                    }
                    if (!(sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity t)) {
                        return false;
                    }
                    int cs = s.getValue(EngineThrusterBlock.SIZE);
                    if (cs > 1) {
                        BlockPos cpos = s.getValue(EngineThrusterBlock.CONTROLLER) ? p : t.controllerPos;
                        // cpos == null 是尚未修正的孤儿成员（中心已被拆），不构成冲突，随后由 formCluster 重新归属
                        if (cpos != null && !center.equals(cpos) && cs >= size) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /** 以中心拼成 size³：先清掉旧结构与立方体内其它小结构，再统一写入归属与方块状态。 */
    private void formCluster(ServerLevel sl, BlockPos center, int size, Direction facing) {
        BlockState oldState = getBlockState();
        if (oldState.getBlock() instanceof EngineThrusterBlock
                && oldState.getValue(EngineThrusterBlock.CONTROLLER)
                && oldState.getValue(EngineThrusterBlock.SIZE) > 1
                && controllerPos == null) {
            disbandCluster(sl, center, oldState, false);
        }

        for (BlockPos p : cube(center, size)) {
            if (!(sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity t)) {
                continue;
            }
            BlockState ps = t.getBlockState();
            if (!(ps.getBlock() instanceof EngineThrusterBlock) || ps.getValue(EngineThrusterBlock.SIZE) <= 1) {
                continue;
            }
            BlockPos cpos = ps.getValue(EngineThrusterBlock.CONTROLLER) ? p : t.controllerPos;
            if (cpos == null || cpos.equals(center)) {
                continue;
            }
            if (sl.getBlockEntity(cpos) instanceof EngineThrusterBlockEntity other) {
                other.disbandCluster(sl, cpos, other.getBlockState(), false);
            }
        }

        for (BlockPos p : cube(center, size)) {
            if (!(sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity t)) {
                continue;
            }
            BlockState ps = t.getBlockState();
            if (!(ps.getBlock() instanceof EngineThrusterBlock)) {
                continue;
            }
            boolean isCenter = p.equals(center);
            t.controllerPos = isCenter ? null : center.immutable();
            t.updateConnectivity = false;
            t.reconcileOnLoad = false;
            t.age = 0;
            t.lightTimer = 0;
            t.setChanged();
            BlockState ns = ps.setValue(EngineThrusterBlock.SIZE, size)
                    .setValue(EngineThrusterBlock.CONTROLLER, isCenter)
                    .setValue(EngineThrusterBlock.ACTIVE, false);
            if (!ns.equals(ps)) {
                sl.setBlock(p, ns, Block.UPDATE_CLIENTS);
            }
        }
        controllerPos = null;
        lightTimer = 0;
        setChanged();
        if (size >= 5) {
            // 仅记录 5³/7³ 以上的大型拼装（3³ 组装/降级较频繁，避免刷屏）
            com.mitc.Mitc.LOGGER.info("[MITC] [thruster] cluster formed: {}x{}x{} centred at {}", size, size, size, center.toShortString());
        }
        if (oldState.getBlock() instanceof EngineThrusterBlock && oldState.getValue(EngineThrusterBlock.ACTIVE)) {
            // 结构变化：先通知客户端熄灭旧光效，下一次 light tick 再按新参数点亮
            sendLightPayload(sl, center, facing, size, false);
        }
    }

    /** 解散以 center 为中心的结构：所有块回到单块；成员错峰重试；如原为点亮状态则补发熄灭包。 */
    private void disbandCluster(ServerLevel sl, BlockPos center, BlockState cstate, boolean notify) {
        if (!(cstate.getBlock() instanceof EngineThrusterBlock)) {
            return;
        }
        int size = cstate.getValue(EngineThrusterBlock.SIZE);
        if (size <= 1) {
            return;
        }
        Direction facing = cstate.getValue(EngineThrusterBlock.FACING);
        boolean wasActive = cstate.getValue(EngineThrusterBlock.ACTIVE);
        long gameTime = sl.getGameTime();
        for (BlockPos p : cube(center, size)) {
            if (!sl.isLoaded(p)) {
                continue;
            }
            BlockState ps = sl.getBlockState(p);
            if (!(ps.getBlock() instanceof EngineThrusterBlock)) {
                continue;
            }
            BlockState ns = ps.setValue(EngineThrusterBlock.SIZE, 1)
                    .setValue(EngineThrusterBlock.CONTROLLER, true)
                    .setValue(EngineThrusterBlock.ACTIVE, false);
            if (!ns.equals(ps)) {
                sl.setBlock(p, ns, Block.UPDATE_CLIENTS);
            }
            if (sl.getBlockEntity(p) instanceof EngineThrusterBlockEntity t) {
                t.controllerPos = null;
                t.age = 0;
                if (p.equals(center)) {
                    t.updateConnectivity = false;
                } else {
                    t.updateConnectivity = true;
                    t.attemptAfterGameTime = gameTime + Math.floorMod(p.hashCode(), 20);
                }
                t.setChanged();
            }
        }
        if (wasActive) {
            sendLightPayload(sl, center, facing, size, false);
        }
    }

    /** 成员块合法性（廉价检查）：中心仍在且是控制块、尺寸/朝向一致、位置在立方体内。 */
    private boolean memberValid(ServerLevel sl, BlockState state) {
        if (controllerPos == null) {
            return true;
        }
        if (!(sl.getBlockEntity(controllerPos) instanceof EngineThrusterBlockEntity ctrl)) {
            return false;
        }
        BlockState cs = ctrl.getBlockState();
        if (!(cs.getBlock() instanceof EngineThrusterBlock)) {
            return false;
        }
        if (!cs.getValue(EngineThrusterBlock.CONTROLLER)) {
            return false;
        }
        int size = state.getValue(EngineThrusterBlock.SIZE);
        if (cs.getValue(EngineThrusterBlock.SIZE) != size) {
            return false;
        }
        if (cs.getValue(EngineThrusterBlock.FACING) != state.getValue(EngineThrusterBlock.FACING)) {
            return false;
        }
        int r = (size - 1) / 2;
        BlockPos d = worldPosition.subtract(controllerPos);
        return Math.abs(d.getX()) <= r && Math.abs(d.getY()) <= r && Math.abs(d.getZ()) <= r;
    }

    /** 退回单块；{@code retry}=true 时下个 tick 会再尝试以自己为中心拼装。 */
    private void resetToSingle(ServerLevel sl, BlockPos pos, BlockState state, boolean retry) {
        controllerPos = null;
        updateConnectivity = retry;
        attemptAfterGameTime = retry ? sl.getGameTime() : 0L;
        BlockState ns = state.setValue(EngineThrusterBlock.SIZE, 1)
                .setValue(EngineThrusterBlock.CONTROLLER, true)
                .setValue(EngineThrusterBlock.ACTIVE, false);
        if (!ns.equals(state)) {
            sl.setBlock(pos, ns, Block.UPDATE_CLIENTS);
        }
        setChanged();
    }

    // ------------------------------------------------------------------ light effect

    /**
     * 推进光效：附近有在线（ACTIVE / FROZEN）且推力目标 &gt; 0 的发动机实例就点亮整结构；
     * 点亮期间每 10 tick 重发一次 keepalive 包，熄灭时补发一次 active=false。
     */
    private void updateLight(ServerLevel sl, BlockPos pos, BlockState state) {
        if (controllerPos != null || !(state.getBlock() instanceof EngineThrusterBlock)) {
            return;
        }
        int size = state.getValue(EngineThrusterBlock.SIZE);
        Direction facing = state.getValue(EngineThrusterBlock.FACING);
        if (!chunksLoaded(sl, pos, size)) {
            return;
        }
        double distance = MitcConfig.THRUSTER_LIGHT_DISTANCE.get();
        double maxD2 = distance * distance;
        MitcState st = MitcEvents.getState(sl.getServer());
        Vec3 center = Vec3.atCenterOf(pos);
        ResourceLocation dim = sl.dimension().location();
        boolean want = false;
        for (EngineInstance inst : st.getInstances()) {
            if (!inst.isActive() || inst.thrustTarget <= 0.0) {
                continue;
            }
            if (!inst.dimension.equals(dim)) {
                continue;
            }
            if (center.distanceToSqr(Vec3.atCenterOf(inst.pos)) > maxD2) {
                continue;
            }
            want = true;
            break;
        }
        boolean activeNow = state.getValue(EngineThrusterBlock.ACTIVE);
        if (activeNow != want) {
            setClusterActive(sl, pos, size, facing, want);
            if (want) {
                // 启动瞬间：点火轰鸣
                sl.playSound(null, pos, MitcSounds.THRUSTER_IGNITE.get(), net.minecraft.sounds.SoundSource.BLOCKS,
                        4.0f, 1.0f - 0.04f * size);
            }
        }
        if (want) {
            if (++loopSoundTimer >= 80) {
                loopSoundTimer = 0;
                sl.playSound(null, pos, MitcSounds.THRUSTER_LOOP.get(), net.minecraft.sounds.SoundSource.BLOCKS,
                        2.0f, 1.0f - 0.04f * size);
            }
        } else {
            loopSoundTimer = 0;
        }
        if (want || activeNow != want) {
            sendLightPayload(sl, pos, facing, size, want);
        }
    }

    private void setClusterActive(ServerLevel sl, BlockPos center, int size, Direction facing, boolean on) {
        for (BlockPos p : cube(center, size)) {
            BlockState s = sl.getBlockState(p);
            if (s.getBlock() instanceof EngineThrusterBlock && s.getValue(EngineThrusterBlock.FACING) == facing
                    && s.getValue(EngineThrusterBlock.ACTIVE) != on) {
                sl.setBlock(p, s.setValue(EngineThrusterBlock.ACTIVE, on), Block.UPDATE_CLIENTS);
            }
        }
    }

    private static void sendLightPayload(ServerLevel sl, BlockPos pos, Direction facing, int size, boolean active) {
        double range = MitcConfig.THRUSTER_LIGHT_RANGE.get();
        PacketDistributor.sendToPlayersNear(sl, null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, range,
                new ThrusterPayload(pos.asLong(), facing.get3DDataValue(), size, active));
    }

    // ------------------------------------------------------------------ status

    void sendStatus(Player player) {
        if (!(level instanceof ServerLevel) || !(player instanceof ServerPlayer sp)) {
            return;
        }
        BlockState state = getBlockState();
        int size = state.getValue(EngineThrusterBlock.SIZE);
        Direction facing = state.getValue(EngineThrusterBlock.FACING);
        boolean ctrl = state.getValue(EngineThrusterBlock.CONTROLLER);
        boolean active = state.getValue(EngineThrusterBlock.ACTIVE);
        sp.sendSystemMessage(Component.literal("§6[MITC]§r 行星发动机推进器 @ "
                + worldPosition.getX() + ", " + worldPosition.getY() + ", " + worldPosition.getZ()));
        sp.sendSystemMessage(Component.literal(" 结构："
                + (size <= 1 ? "1×1×1（单块）" : size + "×" + size + "×" + size + " 多方块")
                + "；角色：" + (ctrl ? "中心（控制块）" : "成员（中心 " + (controllerPos == null ? "?" : controllerPos.toShortString()) + "）")));
        sp.sendSystemMessage(Component.literal(" 喷口朝向：" + facing.getName() + "；光效：" + (active ? "§a运行中（点亮）§r" : "§7未启动§r")));
        sp.sendSystemMessage(Component.literal(" §7规则：1/3/5/7 自动拼装（以结构几何中心为控制块）；缺块自动退回上一级结构或全部单块；"
                + "发动机处于受控/冻结且推力目标 > 0 时点亮 §r"));
    }

    // ------------------------------------------------------------------ helpers

    /** 立方体覆盖的所有区块是否已加载（避免跨区块多方块把未加载当成缺块，也避免强制加载区块）。 */
    private static boolean chunksLoaded(ServerLevel sl, BlockPos center, int size) {
        int r = (size - 1) / 2;
        int x0 = (center.getX() - r) >> 4;
        int x1 = (center.getX() + r) >> 4;
        int z0 = (center.getZ() - r) >> 4;
        int z1 = (center.getZ() + r) >> 4;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                if (!sl.hasChunk(cx, cz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 以 center 为中心、边长 size 的全部方块坐标（size 为奇数）。 */
    private static List<BlockPos> cube(BlockPos center, int size) {
        int r = (size - 1) / 2;
        List<BlockPos> list = new ArrayList<>(size * size * size);
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    list.add(center.offset(dx, dy, dz));
                }
            }
        }
        return list;
    }
}
