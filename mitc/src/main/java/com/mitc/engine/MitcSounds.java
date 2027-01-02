package com.mitc.engine;

import com.mitc.Mitc;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * mitc 自定义音效（由资源包 {@code assets/mitc/sounds/} 下的 ogg 提供，见 sounds.json）。
 *
 * <ul>
 *   <li>{@code mitc:thruster_ignite} —— 推进器点亮瞬间的点火轰鸣；</li>
 *   <li>{@code mitc:thruster_loop} —— 点亮期间的循环推进轰鸣（服务端每 80 tick 重播一次，客户端按位置衰减）。</li>
 * </ul>
 */
public final class MitcSounds {
    private MitcSounds() {
    }

    public static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, Mitc.MODID);

    public static final DeferredHolder<SoundEvent, SoundEvent> THRUSTER_IGNITE = SOUNDS.register(
            "thruster_ignite", () -> SoundEvent.createVariableRangeEvent(Mitc.rl("thruster_ignite")));
    public static final DeferredHolder<SoundEvent, SoundEvent> THRUSTER_LOOP = SOUNDS.register(
            "thruster_loop", () -> SoundEvent.createVariableRangeEvent(Mitc.rl("thruster_loop")));

    public static void register(IEventBus modEventBus) {
        SOUNDS.register(modEventBus);
    }
}
