package com.mitc.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 氦闪演出阶段同步包（服务端 → 客户端）。
 *
 * <p>服务端在每次阶段切换时广播给全服玩家；玩家登录且演出进行中时单独补发当前阶段。
 * 包内只描述客户端演出所需信息，不携带 move/speed 等隐藏变量。</p>
 *
 * @param stage    当前阶段（{@link com.mitc.core.FlashEvent#id}）
 * @param outcome  分支结果：0 未定 / 1 幸存 / 2 失败
 * @param elapsed  当前阶段内已经过的 tick（中途加入时客户端据此快进）
 * @param duration 当前阶段总 tick
 */
public record FlashPayload(int stage, int outcome, int elapsed, int duration) implements CustomPacketPayload {
    public static final Type<FlashPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("mitc", "flash_stage"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FlashPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, FlashPayload::stage,
            ByteBufCodecs.VAR_INT, FlashPayload::outcome,
            ByteBufCodecs.VAR_INT, FlashPayload::elapsed,
            ByteBufCodecs.VAR_INT, FlashPayload::duration,
            FlashPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
