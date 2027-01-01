package com.mitc.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * mitcd 的事件接线：注册命令、启动快照、固定间隔采样与日切换自动写入。
 *
 * <p>所有写文件动作都在游戏目录下的 {@code mitcd/} 内：
 * <ul>
 *   <li>{@code boot.json}      每次服务器启动完成时写一次完整快照</li>
 *   <li>{@code latest.json}    最近一次完整快照（启动、日切换或 /mitcd dump 时刷新）</li>
 *   <li>{@code dump-<label>.json}  /mitcd dump <label> 的定向快照</li>
 *   <li>{@code days.jsonl}     每跨一个结算日追加一行（含当日状态摘要）</li>
 * </ul>
 * 内存中另有固定间隔样本环形缓冲（默认每 100 tick 一条，最多 720 条），随快照输出到 {@code history} 段。</p>
 */
public final class MitcdEvents {
    /** 固定间隔样本的 tick 间隔。 */
    public static final int SAMPLE_INTERVAL_TICKS = 100;
    /** 环形缓冲容量（100 tick 一条 → 约 1 小时）。 */
    public static final int SAMPLE_RING_CAPACITY = 720;

    private static final Object LOCK = new Object();
    private static final Deque<JsonObject> SAMPLES = new ArrayDeque<>();
    private static int lastWorldDay = Integer.MIN_VALUE;
    private static int lastMitcDay = Integer.MIN_VALUE;

    private MitcdEvents() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(MitcdEvents::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(MitcdEvents::onServerStarted);
        NeoForge.EVENT_BUS.addListener(MitcdEvents::onServerTick);
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        MitcdCommands.register(event.getDispatcher());
    }

    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        synchronized (LOCK) {
            lastWorldDay = Integer.MIN_VALUE;
            lastMitcDay = Integer.MIN_VALUE;
            SAMPLES.clear();
        }
        try {
            String json = MitcdDump.snapshot(server).toString();
            MitcdFiles.write("boot.json", json);
            MitcdFiles.write("latest.json", json);
            Mitcd.LOGGER.info("[mitcd] boot snapshot written ({} chars)", json.length());
        } catch (Throwable t) {
            Mitcd.LOGGER.error("[mitcd] failed to write boot snapshot", t);
        }
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        long gameTime = overworld.getGameTime();
        int worldDay = (int) (gameTime / 24000L);
        int mitcDay = MitcdDump.mitcDay(server);
        boolean dayChanged = false;
        synchronized (LOCK) {
            if (lastWorldDay == Integer.MIN_VALUE) {
                lastWorldDay = worldDay;
                lastMitcDay = mitcDay;
            }
            if (worldDay != lastWorldDay || mitcDay != lastMitcDay) {
                lastWorldDay = worldDay;
                lastMitcDay = mitcDay;
                dayChanged = true;
            }
        }
        try {
            if (dayChanged) {
                JsonObject line = MitcdDump.dayRecord(server);
                MitcdFiles.appendLine("days.jsonl", line.toString());
                String json = MitcdDump.snapshot(server).toString();
                MitcdFiles.write("latest.json", json);
                Mitcd.LOGGER.info("[mitcd] day change -> days.jsonl + latest.json (worldDay={}, mitcDay={})",
                        worldDay, mitcDay);
            }
            if (gameTime % SAMPLE_INTERVAL_TICKS == 0) {
                JsonObject sample = MitcdDump.sample(server);
                synchronized (LOCK) {
                    if (SAMPLES.size() >= SAMPLE_RING_CAPACITY) {
                        SAMPLES.removeFirst();
                    }
                    SAMPLES.addLast(sample);
                }
            }
        } catch (Throwable t) {
            Mitcd.LOGGER.error("[mitcd] tick hook failed", t);
        }
    }

    /** 返回样本环形缓冲的拷贝（按时间顺序）。 */
    public static JsonArray samples() {
        JsonArray arr = new JsonArray();
        synchronized (LOCK) {
            for (JsonObject o : SAMPLES) {
                arr.add(o);
            }
        }
        return arr;
    }
}
