package com.mitc.engine;

import com.mojang.serialization.MapCodec;

/** 行星发动机输出口：只输出。 */
public class EngineOutputPortBlock extends EnginePortBlock {
    public static final MapCodec<EngineOutputPortBlock> CODEC = simpleCodec(EngineOutputPortBlock::new);

    public EngineOutputPortBlock(Properties properties) {
        super(properties, PortMode.OUTPUT);
    }

    @Override
    protected MapCodec<? extends net.minecraft.world.level.block.BaseEntityBlock> codec() {
        return CODEC;
    }
}
