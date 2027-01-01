package com.mitc.debug;

import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import net.neoforged.fml.loading.FMLPaths;

/**
 * 伴生监视进程启动器（参考 Crash Assistant 的 app 进程）：
 * 在 mitc_debug 模组构造时以独立 java 进程启动同 jar 内的
 * {@code com.mitc.debug.watch.MitcdWatch}，它会在整个游戏加载与运行期间持续输出
 * {@code <gameDir>/mitcd/launch/status.json}、{@code events.jsonl} 与结束后的 {@code final-*.json}。
 *
 * <p>监视进程自带单实例锁（{@code mitcd/launch/watch.lock}）：若已有实例在跑，新进程会立即退出；
 * 它会在游戏进程退出后写完整报告并在 {@code --exit-after-exit-seconds} 后自行结束。</p>
 */
final class MitcdWatchLauncher {
    private static final String WATCH_MAIN = "com.mitc.debug.watch.MitcdWatch";
    private static final long EXIT_AFTER_EXIT_SECONDS = 30;

    private MitcdWatchLauncher() {
    }

    static void ensureRunning() {
        try {
            Path selfJar = locateSelfJar();
            if (selfJar == null || selfJar.getParent() == null) {
                Mitcd.LOGGER.warn("[mitcd] watcher not started: cannot locate own jar (path={})", selfJar);
                return;
            }
            Path gameDir = FMLPaths.GAMEDIR.get().toAbsolutePath().normalize();
            Path javaExe = locateJava();
            if (javaExe == null) {
                Mitcd.LOGGER.warn("[mitcd] watcher not started: no java executable found");
                return;
            }
            // 捕获伴生进程的 stdout/stderr 便于排查（参考 Crash Assistant 的 app 输出日志）
            Path outDir = gameDir.resolve("mitcd").resolve("launch");
            Files.createDirectories(outDir);
            ProcessBuilder pb = new ProcessBuilder(
                    javaExe.toString(),
                    "-Xms16m", "-Xmx128m",
                    "-Dfile.encoding=UTF-8",
                    "-cp", selfJar.toString(),
                    WATCH_MAIN,
                    "--gameDir", gameDir.toString(),
                    "--interval-ms", "1000",
                    "--stall-seconds", "60",
                    "--duration-seconds", "0",
                    "--exit-after-exit-seconds", Long.toString(EXIT_AFTER_EXIT_SECONDS));
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(outDir.resolve("watch-spawn.out").toFile()));
            pb.redirectError(ProcessBuilder.Redirect.appendTo(outDir.resolve("watch-spawn.err").toFile()));
            try {
                pb.redirectInput(ProcessBuilder.Redirect.from(new File("NUL")));
            } catch (Throwable ignored) {
                // 非 Windows 或 NUL 不可用：忽略，退回默认 stdin
            }
            pb.directory(gameDir.toFile());
            Process p = pb.start();
            Mitcd.LOGGER.info("[mitcd] watcher process spawned: pid={} jar={} gameDir={}",
                    p.pid(), selfJar, gameDir);
        } catch (Throwable t) {
            Mitcd.LOGGER.warn("[mitcd] failed to spawn watcher process: {}", t.toString());
        }
    }

    /** 模组自身 jar 路径（必须是真实存在的 .jar 文件或开发目录 classes，不能是根路径）。 */
    private static Path locateSelfJar() {
        try {
            var container = net.neoforged.fml.ModList.get().getModContainerById(Mitcd.MODID);
            if (container.isPresent()) {
                Path p = container.get().getModInfo().getOwningFile().getFile().getFilePath();
                if (p != null && Files.isRegularFile(p)) {
                    return p.toAbsolutePath().normalize();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            URI uri = Mitcd.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path p = Paths.get(uri);
            if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase().endsWith(".jar")) {
                return p.toAbsolutePath().normalize();
            }
            if (Files.isDirectory(p) && p.getParent() != null) {
                return p.toAbsolutePath().normalize();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Path locateJava() {
        String home = System.getProperty("java.home");
        if (home != null && !home.isBlank()) {
            File bin = new File(home, "bin");
            // 优先 java.exe：标准输出/错误可被重定向捕获（javaw 无控制台句柄）；两者均已重定向，不会弹窗
            File java = new File(bin, "java.exe");
            if (java.isFile()) {
                return java.toPath();
            }
            File javaw = new File(bin, "javaw.exe");
            if (javaw.isFile()) {
                return javaw.toPath();
            }
            File javaUnix = new File(bin, "java");
            if (javaUnix.isFile()) {
                return javaUnix.toPath();
            }
        }
        return null;
    }
}
