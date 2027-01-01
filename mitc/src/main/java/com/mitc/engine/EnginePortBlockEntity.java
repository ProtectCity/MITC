package com.mitc.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 行星发动机端口方块实体（输入口 / 输出口 / 输入输出口共用类型）。
 *
 * <p>目前仅承载端口类型；能量（FE）与流体（水、蒸汽等）的输入/输出能力将在发动机 T1–T5
 * 能源与流体逻辑实装时挂到该方块实体上。</p>
 */
public class EnginePortBlockEntity extends BlockEntity {
    public EnginePortBlockEntity(BlockPos pos, BlockState state) {
        super(MitcBlocks.ENGINE_PORT_BE.get(), pos, state);
    }

    public EnginePortBlock.PortMode mode() {
        return getBlockState().getBlock() instanceof EnginePortBlock port ? port.mode() : EnginePortBlock.PortMode.BOTH;
    }
}
