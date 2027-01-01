package com.mitc.debug;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.neoforged.fml.loading.FMLPaths;

/**
 * options.txt 守卫（游戏侧）。
 *
 * <p>背景：资源重载失败时原版会执行 {@code clearResourcePacksOnError}——把玩家选中的资源包全部清空并写回
 * options.txt；如果重试仍然失败还会一直卡在 MOJANG 画面。为防再次丢失配置，本类在模组构造阶段
 * （早于 Minecraft 读取 options.txt）把 options.txt 原样快照到
 * {@code <gameDir>/mitcd/options-history/}：</p>
 * <ul>
 *   <li>{@code prelaunch.txt} —— 本次启动前的最后快照，供 watcher 在检测到重载失败后手术式恢复资源包两行；</li>
 *   <li>{@code snap-<yyyyMMdd-HHmmss>.txt} —— 内容有变化时追加一份历史快照（保留最近 20 份）。</li>
 * </ul>
 *
 * <p>面向 AI 调试：快照失败只记日志，不抛异常、不影响启动。</p>
 */
public final class OptionsGuard {
    /** 历史快照保留份数。 */
    private static final int KEEP_SNAPSHOTS = 20;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private OptionsGuard() {
    }

    /** 在模组构造阶段调用：把当前 options.txt 存为 prelaunch 快照并视情况追加历史快照。 */
    public static void snapshotOnLaunch() {
        try {
            Path gameDir = FMLPaths.GAMEDIR.get().toAbsolutePath().normalize();
            Path options = gameDir.resolve("options.txt");
            if (!Files.isRegularFile(options)) {
                return;
            }
            Path dir = gameDir.resolve(Mitcd.SHORT).resolve("options-history");
            Files.createDirectories(dir);
            byte[] data = Files.readAllBytes(options);
            Path prelaunch = dir.resolve("prelaunch.txt");
            byte[] previous = Files.isRegularFile(prelaunch) ? Files.readAllBytes(prelaunch) : null;
            Files.write(prelaunch, data);
            boolean appended = false;
            if (previous == null || !Arrays.equals(previous, data)) {
                String name = "snap-" + LocalDateTime.now().format(TS) + ".txt";
                Path target = dir.resolve(name);
                int n = 1;
                while (Files.exists(target)) {
                    target = dir.resolve("snap-" + LocalDateTime.now().format(TS) + "-" + (n++) + ".txt");
                }
                Files.write(target, data);
                appended = true;
                prune(dir);
            }
            Mitcd.LOGGER.info("[mitcd] options snapshot: user_packs={} total_packs={} appended={}",
                    countUserPacks(data), countTotalPacks(data), appended);
        } catch (Throwable t) {
            Mitcd.LOGGER.warn("[mitcd] options snapshot failed: {}", t.toString());
        }
    }

    /** 把 byte[] 按 UTF-8 解码并返回 resourcePacks 里的 file/ 条目数（玩家自选资源包）。 */
    static int countUserPacks(byte[] data) {
        String line = findResourcePacksLine(new String(data, StandardCharsets.UTF_8), "resourcePacks:");
        return countOccurrences(line, "\"file/");
    }

    /** 返回 resourcePacks 里的条目总数（粗算：引号包裹的逗号分隔项）。 */
    static int countTotalPacks(byte[] data) {
        String line = findResourcePacksLine(new String(data, StandardCharsets.UTF_8), "resourcePacks:");
        String v = valueOf(line);
        if (v == null || v.length() <= 2) {
            return 0;
        }
        String inner = v.substring(1, v.length() - 1).trim();
        if (inner.isEmpty()) {
            return 0;
        }
        int count = 1;
        boolean inString = false;
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c == '"') {
                inString = !inString;
            } else if (c == ',' && !inString) {
                count++;
            }
        }
        return count;
    }

    private static int countOccurrences(String s, String needle) {
        if (s == null) {
            return 0;
        }
        int n = 0;
        int from = 0;
        while ((from = s.indexOf(needle, from)) >= 0) {
            n++;
            from += needle.length();
        }
        return n;
    }

    private static String findResourcePacksLine(String content, String prefix) {
        if (content == null) {
            return null;
        }
        for (String raw : content.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.startsWith(prefix)) {
                return line;
            }
        }
        return null;
    }

    private static String valueOf(String line) {
        if (line == null) {
            return null;
        }
        int idx = line.indexOf(':');
        return idx < 0 ? null : line.substring(idx + 1).trim();
    }

    private static void prune(Path dir) throws IOException {
        List<Path> snaps = new ArrayList<>();
        try (Stream<Path> st = Files.list(dir)) {
            st.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.startsWith("snap-") && n.endsWith(".txt");
                    })
                    .forEach(snaps::add);
        }
        if (snaps.size() <= KEEP_SNAPSHOTS) {
            return;
        }
        snaps.sort(Comparator.comparingLong(p -> {
            try {
                return Files.getLastModifiedTime(p).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }));
        int remove = snaps.size() - KEEP_SNAPSHOTS;
        for (int i = 0; i < remove; i++) {
            try {
                Files.deleteIfExists(snaps.get(i));
            } catch (IOException ignored) {
            }
        }
    }
}
