package com.mitc.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 推进器光效同步包（服务端 → 客户端）。
 *
 * <p>推进器中心块在点亮期间每 10 tick 向附近玩家重发一次（keepalive）；熄灭或结构变化时补发
 * {@code active=false}。客户端收到后登记/更新该推进器的位置、喷口朝向、结构边长，并在
 * {@code active=true} 时于喷口面持续生成推进羽流粒子；超过 60 tick 未收到刷新自动过期。</p>
 *
 * @param pos    推进器中心块坐标（{@code BlockPos.asLong()}）
 * @param facing 喷口朝向（{@code Direction.get3DDataValue()}）
 * @param size   结构边长：1 / 3 / 5 / 7
 * @param active 是否点亮
 */
public record ThrusterPayload(long pos, int facing, int size, boolean active) implements CustomPacketPayload {
    public static final Type<ThrusterPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("mitc", "thruster_light"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ThrusterPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, ThrusterPayload::pos,
            ByteBufCodecs.VAR_INT, ThrusterPayload::facing,
            ByteBufCodecs.VAR_INT, ThrusterPayload::size,
            ByteBufCodecs.BOOL, ThrusterPayload::active,
            ThrusterPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
