package com.mitc.engine;

import com.mojang.serialization.MapCodec;

/** 行星发动机输入/输出口：同时具备输入与输出两种能力。 */
public class EngineIoPortBlock extends EnginePortBlock {
    public static final MapCodec<EngineIoPortBlock> CODEC = simpleCodec(EngineIoPortBlock::new);

    public EngineIoPortBlock(Properties properties) {
        super(properties, PortMode.BOTH);
    }

    @Override
    protected MapCodec<? extends net.minecraft.world.level.block.BaseEntityBlock> codec() {
        return CODEC;
    }
}
