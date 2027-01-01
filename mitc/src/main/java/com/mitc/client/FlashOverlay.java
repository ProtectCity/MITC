package com.mitc.client;

import com.mitc.core.FlashEvent;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * 氦闪演出全屏叠加层（纯客户端、程序化绘制，设计 2.2 / 计划 B4）。
 *
 * <ul>
 *   <li>GROWING：天空泛橙，太阳（日轮）由小加速变大，轰鸣逐级加强；</li>
 *   <li>PEAK：日轮最大并闪白一瞬；</li>
 *   <li>SHRINK（幸存）：日轮急剧缩小，日冕物质沿径向抛射（确定性伪随机粒子带拖尾），天空转暗；</li>
 *   <li>WHITE_OUT（失败）：全屏白屏，保持后部分消散；</li>
 *   <li>DONE（失败）：白雾残留淡出 + 失败提示字幕约 9 秒。</li>
 * </ul>
 */
public final class FlashOverlay implements LayeredDraw.Layer {
    private static final int PARTICLE_COUNT = 110;
    private static final int TAIL_STEPS = 6;
    private static final long PARTICLE_SEED = 0x4D495443L; // "MITC"

    /** 已触发的轰鸣级数（0..3），阶段切换时复位。由渲染线程读写。 */
    private static volatile int rumbleStep = -1;

    static void onStageChanged() {
        rumbleStep = -1;
    }

    @Override
    public void render(GuiGraphics gg, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.options == null || mc.options.hideGui) {
            return;
        }
        int w = gg.guiWidth();
        int h = gg.guiHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        FlashEvent stage = ClientFlash.stage();
        float p = ClientFlash.progress();
        switch (stage) {
            case GROWING -> renderGrowing(gg, w, h, p);
            case PEAK -> renderPeak(gg, w, h, p);
            case SHRINK -> renderShrink(gg, w, h, p);
            case WHITE_OUT -> renderWhiteOut(gg, w, h, p);
            case DONE -> renderFailBanner(gg, mc, w, h);
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------ stages

    private static void renderGrowing(GuiGraphics gg, int w, int h, float p) {
        int step = p < 0.35f ? 0 : p < 0.65f ? 1 : p < 0.90f ? 2 : 3;
        if (step > rumbleStep) {
            rumbleStep = step;
            switch (step) {
                case 1 -> ClientFlash.playRumble(0.55f, 0.50f);
                case 2 -> ClientFlash.playRumble(0.80f, 0.46f);
                case 3 -> ClientFlash.playRumble(1.00f, 0.42f);
                default -> {
                    // 第 1 声在阶段切换（GROWING 包到达）时已播放
                }
            }
        }
        float minWH = Math.min(w, h);
        float ease = p * p; // 视觉上加速变大
        float r = (0.05f + 0.50f * ease) * minWH;
        int skyAlpha = (int) (Mth.clamp(0.05f + 0.22f * p, 0f, 1f) * 255f);
        gg.fill(0, 0, w, h, (skyAlpha << 24) | 0x5A1C06);
        drawSun(gg, w / 2f, h * 0.30f, r, 1.0f);
    }

    private static void renderPeak(GuiGraphics gg, int w, int h, float p) {
        float rPeak = 0.55f * Math.min(w, h);
        float r = rPeak * (1.0f + 0.03f * (float) Math.sin(p * Math.PI));
        gg.fill(0, 0, w, h, ((int) (0.28f * 255f) << 24) | 0x7A2A08);
        drawSun(gg, w / 2f, h * 0.30f, r, 1.0f);
        // 峰值闪光：快速亮起再回落
        float flash = p < 0.35f ? p / 0.35f : 1.0f - (p - 0.35f) / 0.65f;
        int a = (int) (Mth.clamp(flash, 0f, 1f) * 0.75f * 255f);
        if (a > 0) {
            gg.fill(0, 0, w, h, (a << 24) | 0xFFFFFF);
        }
    }

    private static void renderShrink(GuiGraphics gg, int w, int h, float p) {
        float minWH = Math.min(w, h);
        float rPeak = 0.55f * minWH;
        float cx = w / 2f;
        float cy = h * 0.30f;
        // 天空由炽橙迅速转暗
        int skyA = (int) ((1f - p) * 0.28f * 255f);
        if (skyA > 0) {
            gg.fill(0, 0, w, h, (skyA << 24) | 0x7A2A08);
        }
        // 日冕抛射物（画在日轮之下）
        drawEjecta(gg, cx, cy, rPeak, Math.max(w, h), p);
        // 日轮急剧缩小
        float r = rPeak * (float) Math.pow(1.0f - p, 2.4) * 0.96f + 2.0f;
        drawSun(gg, cx, cy, r, Math.max(0.25f, 1.0f - p));
    }

    private static void renderWhiteOut(GuiGraphics gg, int w, int h, float p) {
        float alpha;
        if (p < 0.25f) {
            alpha = p / 0.25f; // 快速涨到全白
        } else if (p < 0.70f) {
            alpha = 1.0f; // 保持全白
        } else {
            alpha = 1.0f - (p - 0.70f) / 0.30f * 0.62f; // 渐消散到约 0.38，交由失败提示层接管
        }
        int a = (int) (Mth.clamp(alpha, 0f, 1f) * 255f);
        gg.fill(0, 0, w, h, (a << 24) | 0xFFFFFF);
    }

    private static void renderFailBanner(GuiGraphics gg, Minecraft mc, int w, int h) {
        long remain = ClientFlash.failBannerRemainingNanos();
        if (remain <= 0L || ClientFlash.outcome() != 2) {
            return;
        }
        float t = 1.0f - remain / (float) ClientFlash.FAIL_BANNER_NANOS; // 0..1 经过比例
        // 白雾残留逐渐淡出
        int fogA = (int) (Mth.clamp((1.0f - t) * 0.38f, 0f, 1f) * 255f);
        if (fogA > 0) {
            gg.fill(0, 0, w, h, (fogA << 24) | 0xE8EEF2);
        }
        // 最后约 2 秒文字淡出
        float textAlpha = t < 0.78f ? 1.0f : Math.max(0f, 1.0f - (t - 0.78f) / 0.22f);
        if (textAlpha <= 0.01f) {
            return;
        }
        int barH = Math.max(44, h / 5);
        int barY = Math.round(h * 0.58f);
        int barA = (int) (Mth.clamp(textAlpha * 0.55f, 0f, 1f) * 255f);
        gg.fill(0, barY, w, barY + barH, (barA << 24) | 0x0A0A0C);
        Component title = Component.translatable("message.mitc.flash.fail.title");
        Component sub = Component.translatable("message.mitc.flash.fail.subtitle");
        int titleY = barY + barH / 2 - 17;
        int subY = barY + barH / 2 + 3;
        drawCentered(gg, mc, title, w, titleY, argb(textAlpha, 0xFFFFFF));
        drawCentered(gg, mc, sub, w, subY, argb(textAlpha * 0.85f, 0xC8CED6));
    }

    // ------------------------------------------------------------------ drawing primitives

    private static void drawSun(GuiGraphics gg, float cx, float cy, float r, float intensity) {
        if (r <= 1.0f || intensity <= 0.01f) {
            return;
        }
        // 外层光晕（由外向内叠加）
        fillCircle(gg, cx, cy, r * 2.30f, argb(0.07f * intensity, 0xFF6A1E00), 4);
        fillCircle(gg, cx, cy, r * 1.65f, argb(0.13f * intensity, 0xFF8A2E00), 3);
        fillCircle(gg, cx, cy, r * 1.28f, argb(0.28f * intensity, 0xFFCC5A10), 2);
        // 日轮本体（分层由外向内变亮）
        fillCircle(gg, cx, cy, r, argb(1.0f * intensity, 0xFFD27A), 2);
        fillCircle(gg, cx, cy, r * 0.86f, argb(1.0f * intensity, 0xFFE8A2), 2);
        fillCircle(gg, cx, cy, r * 0.68f, argb(1.0f * intensity, 0xFFF6D8), 2);
        fillCircle(gg, cx, cy, r * 0.40f, argb(1.0f * intensity, 0xFFFFFF), 1);
    }

    private static void drawEjecta(GuiGraphics gg, float cx, float cy, float rPeak, float diag, float p) {
        long seed = PARTICLE_SEED;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            // 确定性线性同余伪随机（每帧同一粒子参数一致，避免闪烁漂移）
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            long r1 = (seed >>> 33) & 0x7FFFFFFFL;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            long r2 = (seed >>> 33) & 0x7FFFFFFFL;
            float ang = (r1 % 3600L) / 3600f * (float) (Math.PI * 2.0);
            float speed = 0.35f + (r2 % 1000L) / 1000f * 1.25f;
            float life = 0.55f + ((r1 >>> 12) % 1000L) / 1000f * 0.45f;
            if (p >= life) {
                continue;
            }
            float t = p / life; // 自身寿命进度 0..1
            float dist = rPeak * 0.95f + speed * diag * 0.5f * (float) Math.pow(p, 0.85);
            float dirX = (float) Math.cos(ang);
            float dirY = (float) Math.sin(ang);
            for (int k = 0; k < TAIL_STEPS; k++) {
                float back = k * (2.5f + speed * 2.0f);
                float px = cx + dirX * (dist - back);
                float py = cy + dirY * (dist - back);
                float alpha = (1.0f - t) * (1.0f - (float) k / TAIL_STEPS);
                int a = (int) (Mth.clamp(alpha, 0f, 1f) * 0.9f * 255f);
                if (a <= 0) {
                    continue;
                }
                int rgb = k == 0 ? 0xFFF6D8 : (k < 3 ? 0xFFB25A : 0xE0541C);
                int sz = Math.max(1, Math.round(3.0f - k * 0.3f));
                int x0 = (int) px - sz / 2;
                int y0 = (int) py - sz / 2;
                gg.fill(x0, y0, x0 + sz, y0 + sz, (a << 24) | rgb);
            }
        }
    }

    private static void fillCircle(GuiGraphics gg, float cx, float cy, float r, int argb, int step) {
        if (r <= 0.5f) {
            return;
        }
        int st = Math.max(1, step);
        int ri = Mth.ceil(r);
        for (int dy = -ri; dy < ri; dy += st) {
            float y = dy + st * 0.5f;
            float rem = r * r - y * y;
            if (rem <= 0f) {
                continue;
            }
            int half = (int) Math.sqrt(rem);
            gg.fill((int) (cx - half), (int) (cy + dy), (int) (cx + half) + 1, (int) (cy + dy) + st, argb);
        }
    }

    private static void drawCentered(GuiGraphics gg, Minecraft mc, Component text, int w, int y, int color) {
        int tw = mc.font.width(text);
        gg.drawString(mc.font, text, (w - tw) / 2, y, color, true);
    }

    private static int argb(float alpha, int rgb) {
        int a = (int) (Mth.clamp(alpha, 0f, 1f) * 255f);
        return (a << 24) | (rgb & 0xFFFFFF);
    }
}
