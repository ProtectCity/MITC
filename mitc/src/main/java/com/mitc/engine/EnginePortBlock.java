package com.mitc.engine;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * 行星发动机端口方块基类：输入口 / 输出口 / 输入输出口。
 *
 * <p>引擎的多方块结构由玩家自行搭建，mitc 不再校验布局；端口方块只负责提供输入 / 输出
 * （能量、流体等）能力。当前阶段仅登记方块与方块实体（能力接口待发动机 T1–T5 实装时挂接）。</p>
 */
public abstract class EnginePortBlock extends BaseEntityBlock {
    public enum PortMode {
        /** 仅输入（能量 / 流体 / 物品）。 */
        INPUT,
        /** 仅输出。 */
        OUTPUT,
        /** 输入 + 输出。 */
        BOTH
    }

    private final PortMode mode;

    protected EnginePortBlock(Properties properties, PortMode mode) {
        super(properties);
        this.mode = mode;
    }

    public PortMode mode() {
        return mode;
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        throw new UnsupportedOperationException("codec is defined on subclasses");
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new EnginePortBlockEntity(pos, state);
    }
}
