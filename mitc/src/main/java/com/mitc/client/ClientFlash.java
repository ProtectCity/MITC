package com.mitc.client;

import com.mitc.core.FlashEvent;
import com.mitc.net.FlashPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * 客户端氦闪演出状态（只读镜像服务端推送的阶段）。
 *
 * <p>进度按本机单调时钟推进（阶段包携带服务端已过 tick 作为偏移），渲染层每帧读取。</p>
 */
public final class ClientFlash {
    public static final long NANOS_PER_TICK = 50_000_000L;
    public static final long FAIL_BANNER_NANOS = 9_000_000_000L;

    private static FlashEvent stage = FlashEvent.IDLE;
    private static int outcome = 0;
    private static int elapsedAtRecv = 0;
    private static int duration = 1;
    private static long recvNanos = 0L;
    private static long failBannerUntilNanos = 0L;

    private ClientFlash() {
    }

    /** 网络包到达（主线程执行）。 */
    public static void onPayload(FlashPayload p) {
        FlashEvent next = FlashEvent.byId(p.stage());
        if (next == FlashEvent.DONE) {
            if (p.outcome() == 2) {
                failBannerUntilNanos = System.nanoTime() + FAIL_BANNER_NANOS;
            }
            stage = FlashEvent.DONE;
            outcome = p.outcome();
            return;
        }
        boolean changed = next != stage;
        stage = next;
        outcome = p.outcome();
        elapsedAtRecv = Math.max(0, p.elapsed());
        duration = Math.max(1, p.duration());
        recvNanos = System.nanoTime();
        if (changed) {
            FlashOverlay.onStageChanged();
            playStageSound(next);
        }
    }

    /** 断开连接时复位，避免残留遮罩。 */
    public static void reset() {
        stage = FlashEvent.IDLE;
        outcome = 0;
        elapsedAtRecv = 0;
        duration = 1;
        recvNanos = 0L;
        failBannerUntilNanos = 0L;
    }

    static FlashEvent stage() {
        return stage;
    }

    static int outcome() {
        return outcome;
    }

    /** 当前阶段进度 0..1（按 20 TPS 假定推进）。 */
    static float progress() {
        long dt = Math.max(0L, System.nanoTime() - recvNanos);
        double ticks = elapsedAtRecv + dt / (double) NANOS_PER_TICK;
        return (float) Math.min(1.0, Math.max(0.0, ticks / duration));
    }

    static long failBannerRemainingNanos() {
        return failBannerUntilNanos - System.nanoTime();
    }

    static void playRumble(float volume, float pitch) {
        play(SoundEvents.ENDER_DRAGON_GROWL, pitch, volume);
    }

    private static void playStageSound(FlashEvent ev) {
        switch (ev) {
            case GROWING -> playRumble(0.35f, 0.50f);
            case PEAK -> {
                play(SoundEvents.GENERIC_EXPLODE.value(), 0.60f, 1.0f);
                play(SoundEvents.LIGHTNING_BOLT_THUNDER, 0.70f, 0.9f);
            }
            case SHRINK -> play(SoundEvents.BEACON_DEACTIVATE, 0.50f, 1.0f);
            case WHITE_OUT -> {
                play(SoundEvents.WARDEN_ROAR, 1.00f, 1.0f);
                play(SoundEvents.LIGHTNING_BOLT_THUNDER, 0.55f, 1.0f);
            }
            default -> {
            }
        }
    }

    private static void play(SoundEvent sound, float pitch, float volume) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) {
            return;
        }
        mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, Math.min(1.0f, Math.max(0.0f, volume))));
    }
}
