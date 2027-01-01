package com.mitc.net;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** mitc 自定义网络包注册（服务端 -> 客户端）。 */
public final class MitcNetwork {
    /** 网络协议版本：改变 payload 结构时递增。 */
    public static final String PROTOCOL_VERSION = "2";

    private MitcNetwork() {
    }

    public static void init(IEventBus modEventBus) {
        modEventBus.addListener(MitcNetwork::onRegisterPayloads);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(PROTOCOL_VERSION)
                .playToClient(FlashPayload.TYPE, FlashPayload.STREAM_CODEC, (payload, context) ->
                        // 仅在客户端执行；专用服务端不会走到这里，因此不会加载客户端类
                        context.enqueueWork(() -> com.mitc.client.ClientFlash.onPayload(payload)))
                .playToClient(ThrusterPayload.TYPE, ThrusterPayload.STREAM_CODEC, (payload, context) ->
                        context.enqueueWork(() -> com.mitc.client.ClientThruster.onPayload(payload)));
    }
}
