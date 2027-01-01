package com.mitc.engine;

import com.mojang.serialization.MapCodec;

/** 行星发动机输入口：只接收输入。 */
public class EngineInputPortBlock extends EnginePortBlock {
    public static final MapCodec<EngineInputPortBlock> CODEC = simpleCodec(EngineInputPortBlock::new);

    public EngineInputPortBlock(Properties properties) {
        super(properties, PortMode.INPUT);
    }

    @Override
    protected MapCodec<? extends net.minecraft.world.level.block.BaseEntityBlock> codec() {
        return CODEC;
    }
}
