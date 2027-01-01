package com.mitc.debug.watch;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * mitcd-watch：独立于 Minecraft 的启动过程监视进程（运作方式参考 Crash Assistant 的独立 java 进程）。
 *
 * <p>它不依赖 Minecraft 类库，不注入游戏进程；启动后常驻，自动发现指定 gameDir 的 Minecraft 进程，
 * 增量解析 {@code logs/latest.log}（及 debug.log / crash-reports / mods 目录），把启动各阶段、
 * 卡点、broken mod state 信号、错误样本、进程内存等以 JSON 持续写入
 * {@code <gameDir>/mitcd/launch/}：</p>
 *
 * <ul>
 *   <li>{@code status.json} —— 实时完整状态（每 {@code --interval-ms} 覆盖一次，原子替换）</li>
 *   <li>{@code events.jsonl} —— 状态/阶段/会话变化事件（追加一行一条）</li>
 *   <li>{@code final-<sessionId>.json} —— 每次启动结束后的完整报告（可用 {@code final-latest.json} 取最近一份）</li>
 *   <li>{@code watch.log} —— 监视进程自身日志</li>
 *   <li>{@code watch.lock} —— 单实例锁（记录 pid）</li>
 * </ul>
 *
 * <p>用法：</p>
 * <pre>
 * java -jar mitcd_watch-0.1.0.jar --gameDir K:\.minecraft\versions\MinecraftIsTooCold
 *   [--interval-ms 1000] [--stall-seconds 60] [--duration-seconds 0] [--once] [--no-process-check] [--max-tail 120]
 * </pre>
 */
public final class MitcdWatch {
    public static final String VERSION = "0.3.0";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");
    private static final Charset GBK = Charset.forName("GBK");

    private static final String[] STAGE_NAMES = {
            "JVM/ModLauncher", "扫描模组", "模组列表/依赖解析", "Mixin 初始化", "Datafixer Bootstrap",
            "客户端初始化/资源重载", "声音/纹理完成", "标题界面", "进入世界"
    };
    private static final String[][] STAGE_PATTERNS = {
            {"ModLauncher running"},
            {"Found mod file"},
            {"Launching target 'forgeclient'", "Mod List:"},
            {"Compatibility level set to JAVA_21"},
            {"Datafixer Bootstrap"},
            {"Backend library: LWJGL", "Reloading ResourceManager"},
            {"OpenAL initialized", "Sound engine started"},
            {"ScreenCustomizationLayer registered: title_screen", "Game took ", "RealmsAvailability"},
            {"Preparing spawn area"}
    };
    private static final Pattern TS_RE = Pattern.compile("^\\[[^\\]]*?(\\d{2}:\\d{2}:\\d{2})\\.\\d+\\]");
    private static final Pattern MOD_FAIL_RE = Pattern.compile("Failed to create mod instance\\.?\\s*(?:ModID:\\s*([\\w.\\-]+))?");
    private static final Pattern GAME_TOOK_RE = Pattern.compile("Game took ([\\d.,]+) seconds to start");
    private static final Pattern MOD_LIST_LINE_RE = Pattern.compile("^\\s+\\S.*\\([a-zA-Z0-9_.\\-]+\\)\\s*$");

    // ---- args ----
    private static Path gameDir;
    private static long intervalMs = 1000;
    private static long stallSeconds = 60;
    private static int durationSeconds = 0;
    private static boolean once = false;
    private static boolean noProcessCheck = false;
    private static int maxTailStatus = 120;
    private static long exitAfterExitSeconds = 0;

    private static Path outDir;
    private static final long startMs = System.currentTimeMillis();
    private static Session session;
    private static String lastVerdict = "";
    private static int lastStageIdx = -1;
    private static boolean lastBroken = false;
    private static long lastEventSessionStart = -1;
    private static long exitNotifiedSession = -1;
    private static boolean shuttingDown = false;
    private static volatile List<ProcInfo> scanCache = List.of();
    private static volatile long scanCacheMs = 0;
    private static volatile long scanCount = 0;

    private MitcdWatch() {
    }

    public static void main(String[] args) {
        try {
            parseArgs(args);
            if (gameDir == null) {
                gameDir = inferGameDir();
            }
            if (gameDir == null) {
                System.err.println("mitcd-watch: --gameDir is required");
                System.exit(2);
            }
            gameDir = gameDir.toAbsolutePath().normalize();
            outDir = gameDir.resolve("mitcd").resolve("launch");
            Files.createDirectories(outDir);
            if (!once && !acquireLock()) {
                log("another watcher is already running for this gameDir; exiting");
                System.exit(3);
            }
            if (shuttingDownHookWanted()) {
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    shuttingDown = true;
                    try {
                        if (session != null && !session.exited) {
                            writeStatus("shutdown");
                        }
                    } catch (Throwable ignored) {
                    }
                }));
            }
            log("started pid=" + ProcessHandle.current().pid() + " gameDir=" + gameDir
                    + " intervalMs=" + intervalMs + " stallSeconds=" + stallSeconds
                    + " once=" + once + " noProcessCheck=" + noProcessCheck);
            if (!noProcessCheck) {
                // 首次同步扫描一次（外部进程查询约 1-3 秒），之后由后台线程刷新缓存
                refreshScanCache();
                startScannerThread();
            }
            long loopStart = System.currentTimeMillis();
            while (true) {
                try {
                    tick();
                } catch (Throwable t) {
                    log("tick error: " + t);
                }
                if (once) {
                    String outJson = session == null ? buildIdleStatus() : buildStatusJson();
                    System.out.write((outJson + "\n").getBytes(StandardCharsets.UTF_8));
                    System.out.flush();
                    break;
                }
                if (exitAfterExitSeconds > 0 && session != null && session.exited && session.exitMs > 0
                        && System.currentTimeMillis() - session.exitMs >= exitAfterExitSeconds * 1000L) {
                    log("game exited more than " + exitAfterExitSeconds + "s ago; watcher exiting");
                    break;
                }
                if (durationSeconds > 0 && System.currentTimeMillis() - loopStart >= durationSeconds * 1000L) {
                    log("duration reached, exiting without killing the game");
                    break;
                }
                Thread.sleep(Math.max(50, intervalMs));
            }
            if (!once) {
                releaseLock();
            }
        } catch (Throwable t) {
            try {
                log("fatal: " + t);
            } catch (Throwable ignored) {
            }
            t.printStackTrace();
            System.exit(1);
        }
    }

    private static boolean shuttingDownHookWanted() {
        return !once;
    }

    private static void parseArgs(String[] args) {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--gameDir" -> gameDir = Paths.get(next(args, ++i));
                case "--interval-ms" -> intervalMs = Long.parseLong(next(args, ++i));
                case "--stall-seconds" -> stallSeconds = Long.parseLong(next(args, ++i));
                case "--duration-seconds" -> durationSeconds = Integer.parseInt(next(args, ++i));
                case "--max-tail" -> maxTailStatus = Integer.parseInt(next(args, ++i));
                case "--exit-after-exit-seconds" -> exitAfterExitSeconds = Long.parseLong(next(args, ++i));
                case "--once" -> once = true;
                case "--no-process-check" -> noProcessCheck = true;
                case "--version" -> {
                    System.out.println("mitcd-watch " + VERSION);
                    System.exit(0);
                }
                default -> {
                    System.err.println("unknown arg: " + a);
                    System.exit(2);
                }
            }
        }
    }

    private static String next(String[] args, int i) {
        if (i >= args.length) {
            System.err.println("missing value for " + args[i - 1]);
            System.exit(2);
        }
        return args[i];
    }

    // ------------------------------------------------------------------ lock

    private static Path lockFile() {
        return outDir.resolve("watch.lock");
    }

    private static boolean acquireLock() {
        try {
            Path lf = lockFile();
            if (Files.isRegularFile(lf)) {
                String s = Files.readString(lf, StandardCharsets.UTF_8).trim();
                String first = s.split("\\s+")[0];
                try {
                    long pid = Long.parseLong(first);
                    Optional<ProcessHandle> ph = ProcessHandle.of(pid);
                    if (ph.isPresent() && ph.get().isAlive() && pid != ProcessHandle.current().pid()) {
                        return false;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            Files.writeString(lf, ProcessHandle.current().pid() + " " + System.currentTimeMillis() + " " + VERSION + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            return true;
        } catch (IOException e) {
            return true;
        }
    }

    private static void releaseLock() {
        try {
            Path lf = lockFile();
            if (Files.isRegularFile(lf)) {
                String s = Files.readString(lf, StandardCharsets.UTF_8).trim();
                if (s.startsWith(ProcessHandle.current().pid() + " ")) {
                    Files.deleteIfExists(lf);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ tick

    private static void tick() throws IOException {
        ProcInfo proc = noProcessCheck ? simulatedProc() : findMcProcess();
        long now = System.currentTimeMillis();
        boolean alive = proc != null;
        // 快速存活确认：扫描缓存可能有数秒延迟，但 ProcessHandle 可直接判定已知 pid 是否存活
        boolean aliveFast = false;
        if (!alive && !noProcessCheck && session != null && !session.exited && session.pid > 0) {
            aliveFast = ProcessHandle.of(session.pid).map(ProcessHandle::isAlive).orElse(false);
        }

        if (session == null) {
            if (proc != null) {
                startSession(proc, now);
            }
        } else {
            // 进程变化 → 结束旧会话 / 开启新会话
            if (proc != null && session.pid != proc.pid) {
                if (!session.exited) {
                    session.exit(now, procStartToEpochMs(session));
                }
                finalizeSession();
                startSession(proc, now);
            } else if (proc == null && !session.exited && !noProcessCheck && !aliveFast) {
                session.exit(now, procStartToEpochMs(session));
                onExitDetected();
            }
        }

        if (session != null) {
            if (!session.exited) {
                session.pidAlive = alive || aliveFast;
                if (proc != null) {
                    session.cpuMs = proc.cpuMs;
                    session.memoryKb = queryMemoryKb(proc.pid);
                    if (session.memoryKb < 0) {
                        session.memoryKb = -1;
                    }
                }
                if (noProcessCheck) {
                    session.memoryKb = -1;
                }
                readNewLog(session, now);
                try {
                    Path dbg = gameDir.resolve("logs").resolve("debug.log");
                    if (Files.isRegularFile(dbg)) {
                        session.debugLogMtimeMs = Files.getLastModifiedTime(dbg).toMillis();
                    }
                } catch (IOException ignored) {
                }
                scanCrashReports(session, now);
                if (noProcessCheck) {
                    // 模拟模式：进程视为始终存活
                    session.pidAlive = true;
                }
            }
            String verdict = computeVerdict(session, now);
            maybeEmitEvents(session, verdict, now);
            writeStatus(verdict);
        } else {
            writeIdle();
        }
    }

    private static void onExitDetected() throws IOException {
        String verdict = computeVerdict(session, System.currentTimeMillis());
        maybeEmitEvents(session, verdict, System.currentTimeMillis());
        writeStatus(verdict);
        if (exitNotifiedSession != session.startMs) {
            exitNotifiedSession = session.startMs;
            finalizeSession();
        }
    }

    private static ProcInfo simulatedProc() {
        ProcInfo p = new ProcInfo();
        p.pid = -1;
        p.commandLine = "(simulated --no-process-check)";
        p.mainClass = "net.minecraft.client.main.Main";
        p.startInstant = Instant.ofEpochMilli(startMs);
        return p;
    }

    private static long startMsForSession(Session s) {
        return s.startMs;
    }

    private static long procStartToEpochMs(Session s) {
        return s.procStartEpochMs;
    }

    private static void startSession(ProcInfo proc, long now) {
        session = new Session();
        session.id = "launch-" + now;
        session.pid = proc.pid;
        session.procStartEpochMs = proc.startInstant == null ? now : proc.startInstant.toEpochMilli();
        session.startMs = now;
        session.pidAlive = true;
        session.commandLine = proc.commandLine;
        session.mainClass = proc.mainClass;
        session.jvmArgs = proc.jvmArgs;
        session.gameArgs = proc.gameArgs;
        session.xmx = findArg(proc.jvmArgs, "-Xmx");
        session.xms = findArg(proc.jvmArgs, "-Xms");
        session.cpuMs = proc.cpuMs;
        session.modsAtStart = listMods();
        session.crashBefore = listCrashReports();
        lastVerdict = "";
        lastStageIdx = -1;
        lastBroken = false;
        log("session start id=" + session.id + " pid=" + session.pid + " mods=" + session.modsAtStart.size());
    }

    // ------------------------------------------------------------------ process discovery

    private static final class ProcInfo {
        long pid;
        String commandLine = "";
        String mainClass = "";
        List<String> jvmArgs = new ArrayList<>();
        List<String> gameArgs = new ArrayList<>();
        Instant startInstant;
        long cpuMs;
    }

    private static Path inferGameDir() {
        List<ProcInfo> found = findMcProcessFor(null);
        if (found.isEmpty()) {
            return null;
        }
        ProcInfo p = found.get(0);
        for (String a : p.gameArgs) {
            if (a.startsWith("--gameDir=")) {
                return Paths.get(a.substring("--gameDir=".length()));
            }
        }
        int i = p.gameArgs.indexOf("--gameDir");
        if (i >= 0 && i + 1 < p.gameArgs.size()) {
            return Paths.get(p.gameArgs.get(i + 1));
        }
        return null;
    }

    private static ProcInfo findMcProcess() {
        List<ProcInfo> cache = scanCache;
        if (cache.isEmpty()) {
            return null;
        }
        ProcInfo best = null;
        long bestStart = Long.MIN_VALUE;
        for (ProcInfo x : cache) {
            long st = x.startInstant == null ? 0 : x.startInstant.toEpochMilli();
            if (st > bestStart) {
                bestStart = st;
                best = x;
            }
        }
        return best;
    }

    private static void startScannerThread() {
        Thread t = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(Math.max(1500, intervalMs * 2));
                    refreshScanCache();
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable th) {
                    log("scanner error: " + th);
                }
            }
        }, "mitcd-watch-scanner");
        t.setDaemon(true);
        t.start();
    }

    private static void refreshScanCache() {
        try {
            List<ProcInfo> res = findMcProcessFor(gameDir);
            scanCache = res == null ? List.of() : res;
            scanCacheMs = System.currentTimeMillis();
            scanCount++;
        } catch (Throwable t) {
            log("refreshScanCache error: " + t);
        }
    }

    /**
     * Windows 上 ProcessHandle 对部分进程（非直接子进程、跨完整性级别）拿不到命令行，
     * 此时退回系统 WMI 查询（由后台线程定期执行，约 1-3 秒一次）。
     */
    private static List<ProcInfo> scanByProcessHandle(Path wantedDir) {
        List<ProcInfo> matches = new ArrayList<>();
        String wantNorm = wantedDir == null ? null : normalizePath(wantedDir.toString());
        try (Stream<ProcessHandle> all = ProcessHandle.allProcesses()) {
            all.forEach(ph -> {
                try {
                    ProcessHandle.Info info = ph.info();
                    if (info == null) {
                        return;
                    }
                    String cmd = info.commandLine().orElse("");
                    if (cmd.isEmpty() || !cmd.toLowerCase(Locale.ROOT).contains("--gamedir")) {
                        return;
                    }
                    ProcInfo p = parseCommandLine(cmd);
                    p.pid = ph.pid();
                    p.startInstant = info.startInstant().orElse(null);
                    p.cpuMs = info.totalCpuDuration().map(d -> d.toMillis()).orElse(-1L);
                    if (wantNorm != null && !matchesGameDir(p, wantNorm)) {
                        return;
                    }
                    matches.add(p);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable t) {
            log("process scan failed: " + t);
        }
        matches.sort(Comparator.comparingLong((ProcInfo x) -> x.startInstant == null ? 0 : x.startInstant.toEpochMilli()).reversed());
        return matches;
    }

    private static boolean matchesGameDir(ProcInfo p, String wantNorm) {
        for (int i = 0; i < p.gameArgs.size(); i++) {
            if (p.gameArgs.get(i).equals("--gameDir") && i + 1 < p.gameArgs.size()) {
                return normalizePath(p.gameArgs.get(i + 1)).equals(wantNorm);
            }
            if (p.gameArgs.get(i).startsWith("--gameDir=")) {
                return normalizePath(p.gameArgs.get(i).substring("--gameDir=".length())).equals(wantNorm);
            }
        }
        return false;
    }

    private static List<ProcInfo> findMcProcessFor(Path wantedDir) {
        List<ProcInfo> fast = scanByProcessHandle(wantedDir);
        if (!fast.isEmpty()) {
            return fast;
        }
        return scanByCimQuery(wantedDir);
    }

    private static List<ProcInfo> scanByCimQuery(Path wantedDir) {
        List<ProcInfo> out = new ArrayList<>();
        String wantNorm = wantedDir == null ? null : normalizePath(wantedDir.toString());
        String script = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\n"
                + "Get-CimInstance Win32_Process -Filter \"Name='java.exe' OR Name='javaw.exe'\" | ForEach-Object {\n"
                + "  $c = $_.CommandLine\n"
                + "  if ($c -and $c -match '--gameDir') {\n"
                + "    [Console]::Out.WriteLine([string]$_.ProcessId + [char]9 + $_.CreationDate.ToUniversalTime().ToString('o') + [char]9 + $c)\n"
                + "  }\n"
                + "}\n";
        try {
            Path scriptFile = outDir.resolve("scan.ps1");
            Files.writeString(scriptFile, script, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", scriptFile.toString());
            Process pr = pb.start();
            byte[] raw = pr.getInputStream().readAllBytes();
            byte[] err = pr.getErrorStream().readAllBytes();
            pr.waitFor();
            if (err.length > 0) {
                String errText = new String(err, StandardCharsets.UTF_8).trim().replace("\n", " | ");
                log("cim scan stderr: " + errText.substring(0, Math.min(300, errText.length())));
            }
            String text = new String(raw, StandardCharsets.UTF_8);
            for (String line : text.split("\\R")) {
                int t1 = line.indexOf('\t');
                int t2 = t1 < 0 ? -1 : line.indexOf('\t', t1 + 1);
                if (t1 <= 0 || t2 <= 0) {
                    continue;
                }
                long pid;
                try {
                    pid = Long.parseLong(line.substring(0, t1).trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                String iso = line.substring(t1 + 1, t2).trim();
                String cmd = line.substring(t2 + 1);
                ProcInfo p = parseCommandLine(cmd);
                p.pid = pid;
                try {
                    p.startInstant = java.time.OffsetDateTime.parse(iso).toInstant();
                } catch (Throwable ignored) {
                    try {
                        p.startInstant = Instant.parse(iso);
                    } catch (Throwable ignored2) {
                    }
                }
                Optional<ProcessHandle> ph = ProcessHandle.of(pid);
                if (ph.isPresent()) {
                    try {
                        p.cpuMs = ph.get().info().totalCpuDuration().map(d -> d.toMillis()).orElse(-1L);
                    } catch (Throwable ignored) {
                    }
                }
                if (wantNorm != null) {
                    String gd = null;
                    for (int i = 0; i < p.gameArgs.size(); i++) {
                        if (p.gameArgs.get(i).equals("--gameDir") && i + 1 < p.gameArgs.size()) {
                            gd = p.gameArgs.get(i + 1);
                            break;
                        }
                        if (p.gameArgs.get(i).startsWith("--gameDir=")) {
                            gd = p.gameArgs.get(i).substring("--gameDir=".length());
                            break;
                        }
                    }
                    if (gd == null || !normalizePath(gd).equals(wantNorm)) {
                        continue;
                    }
                }
                out.add(p);
            }
        } catch (Throwable t) {
            log("cim scan failed: " + t);
        }
        return out;
    }

    private static String normalizePath(String s) {
        String t = s.replace('/', '\\').trim();
        while (t.length() > 3 && t.endsWith("\\")) {
            t = t.substring(0, t.length() - 1);
        }
        return t.toLowerCase(Locale.ROOT);
    }

    /** 简单命令行分词：支持双引号，丢弃超长 classpath/modulepath 值。 */
    private static ProcInfo parseCommandLine(String cmd) {
        ProcInfo p = new ProcInfo();
        p.commandLine = cmd;
        List<String> tok = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQ = false;
        for (int i = 0; i < cmd.length(); i++) {
            char c = cmd.charAt(i);
            if (c == '"') {
                inQ = !inQ;
            } else if (Character.isWhitespace(c) && !inQ) {
                if (cur.length() > 0) {
                    tok.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            tok.add(cur.toString());
        }
        int mainIdx = -1;
        for (int i = 0; i < tok.size(); i++) {
            String s = tok.get(i);
            if (s.equals("net.minecraft.client.main.Main") || s.equals("cpw.mods.bootstraplauncher.BootstrapLauncher")) {
                mainIdx = i;
                break;
            }
        }
        if (mainIdx < 0) {
            for (int i = 0; i < tok.size(); i++) {
                if (tok.get(i).contains("net.minecraft.client.main.Main")) {
                    mainIdx = i;
                    break;
                }
            }
        }
        int jvmEnd = mainIdx < 0 ? tok.size() : mainIdx;
        for (int i = 1; i < jvmEnd; i++) {
            String s = tok.get(i);
            if (s.equals("-cp") || s.equals("-classpath") || s.equals("--class-path") || s.equals("--module-path") || s.equals("-p")) {
                i++;
                p.jvmArgs.add(s + " <omitted>");
                continue;
            }
            if (s.length() > 300) {
                p.jvmArgs.add(s.substring(0, 80) + "...<len=" + s.length() + ">");
            } else {
                p.jvmArgs.add(s);
            }
        }
        if (mainIdx >= 0) {
            p.mainClass = tok.get(mainIdx);
            for (int i = mainIdx + 1; i < tok.size(); i++) {
                String s = tok.get(i);
                if (s.length() > 400) {
                    p.gameArgs.add(s.substring(0, 120) + "...<len=" + s.length() + ">");
                } else {
                    p.gameArgs.add(s);
                }
            }
        }
        return p;
    }

    private static String findArg(List<String> args, String prefix) {
        for (String a : args) {
            if (a.startsWith(prefix)) {
                return a.substring(prefix.length());
            }
        }
        return null;
    }

    private static long queryMemoryKb(long pid) {
        if (pid <= 0) {
            return -1;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("tasklist", "/FI", "PID eq " + pid, "/FO", "CSV", "/NH");
            pb.redirectErrorStream(true);
            Process pr = pb.start();
            byte[] out = pr.getInputStream().readAllBytes();
            pr.waitFor();
            String s = new String(out, GBK);
            for (String line : s.split("\\R")) {
                line = line.trim();
                if (!line.startsWith("\"")) {
                    continue;
                }
                String[] parts = line.split("\",\"");
                if (parts.length >= 5) {
                    String mem = parts[4].replace("\"", "").replace(",", "").replace("K", "").replace("k", "").trim();
                    int sp = mem.indexOf(' ');
                    if (sp > 0) {
                        mem = mem.substring(0, sp);
                    }
                    try {
                        return Long.parseLong(mem.trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    // ------------------------------------------------------------------ session data

    private static final class Session {
        String id;
        long pid;
        long procStartEpochMs;
        long startMs;
        long exitMs = -1;
        boolean exited = false;
        boolean pidAlive = true;
        String exitReason = "";
        String commandLine = "";
        String mainClass = "";
        List<String> jvmArgs = new ArrayList<>();
        List<String> gameArgs = new ArrayList<>();
        String xmx;
        String xms;
        long cpuMs = -1;
        long memoryKb = -1;

        boolean[] stageSeen = new boolean[STAGE_NAMES.length];
        long[] stageFirstMs = new long[STAGE_NAMES.length];
        String[] stageFirstLogTs = new String[STAGE_NAMES.length];

        int currentStage = -1;
        long logLines = 0;
        long warnCount = 0;
        long errorCount = 0;
        long modFiles = 0;
        boolean modListSeen = false;
        int modListCount = 0;
        boolean parsingModList = false;
        boolean titleReached = false;
        boolean soundStarted = false;
        boolean openal = false;
        boolean backendLwjgl = false;
        boolean datafixer = false;
        boolean mixinInit = false;
        boolean launchingTarget = false;
        boolean inWorld = false;
        int resourceReloadCount = 0;
        Double gameTookSeconds = null;
        boolean brokenModState = false;
        long cowardlyCount = 0;
        long failedModInstanceCount = 0;
        final List<String> modInstanceFailures = new ArrayList<>();
        final List<String> initErrors = new ArrayList<>();
        final List<String> loadingExceptions = new ArrayList<>();
        final List<String> errorSamples = new ArrayList<>();
        final Deque<String> tail = new ArrayDeque<>();
        final Deque<String> mitcLines = new ArrayDeque<>();
        final Set<String> crashReportsNew = new HashSet<>();
        boolean reloadError = false;
        String reloadErrorLine = "";
        int reloadTraceRemaining = 0;
        final List<String> reloadErrorTrace = new ArrayList<>();
        boolean optionsRestored = false;
        String optionsRestoreNote = "";
        List<String> modsAtStart = new ArrayList<>();
        Set<String> crashBefore = new HashSet<>();

        long logOffset = 0;
        String partialLine = "";
        long lastLineWallMs = 0;
        long debugLogMtimeMs = 0;
        long lastLogSize = 0;
        long lastLogMtimeMs = 0;
        String lastLine = "";
        boolean freshLogConfirmed = false;
        boolean logStaleWaited = false;
        String logGameDir = null;

        void exit(long now, long unused) {
            this.exited = true;
            this.exitMs = now;
            this.pidAlive = false;
        }
    }

    // ------------------------------------------------------------------ log reading

    private static void readNewLog(Session s, long now) {
        Path latest = gameDir.resolve("logs").resolve("latest.log");
        if (!Files.isRegularFile(latest)) {
            return;
        }
        long size;
        long mtime;
        try {
            size = Files.size(latest);
            mtime = Files.getLastModifiedTime(latest).toMillis();
        } catch (IOException e) {
            return;
        }
        if (!s.freshLogConfirmed) {
            // 等新日志出现（mtime 晚于进程启动前 2 秒），避免读到上一次启动残留的 latest.log
            if (s.procStartEpochMs > 0 && mtime < s.procStartEpochMs - 2000) {
                s.logStaleWaited = true;
                return;
            }
            s.freshLogConfirmed = true;
            s.logOffset = 0;
            s.partialLine = "";
        }
        if (size < s.logOffset) {
            // 日志被截断/轮转（新的启动）
            s.logOffset = 0;
            s.partialLine = "";
        }
        if (size == s.logOffset) {
            s.lastLogSize = size;
            s.lastLogMtimeMs = mtime;
            return;
        }
        try (java.nio.channels.SeekableByteChannel ch = Files.newByteChannel(latest, StandardOpenOption.READ)) {
            ch.position(s.logOffset);
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate((int) Math.min(size - s.logOffset, 4 * 1024 * 1024));
            int n = ch.read(buf);
            if (n <= 0) {
                return;
            }
            s.logOffset += n;
            String chunk = new String(buf.array(), 0, n, StandardCharsets.UTF_8);
            String data = s.partialLine + chunk;
            String[] lines = data.split("\n", -1);
            boolean endsWithNewline = data.endsWith("\n");
            int limit = lines.length - (endsWithNewline ? 0 : 1);
            for (int i = 0; i < limit; i++) {
                String line = lines[i];
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                onLine(s, line, now);
            }
            s.partialLine = endsWithNewline ? "" : (lines.length > 0 ? lines[lines.length - 1] : "");
        } catch (IOException e) {
            log("log read error: " + e);
        }
        s.lastLogSize = size;
        s.lastLogMtimeMs = mtime;
    }

    private static void onLine(Session s, String line, long now) {
        s.logLines++;
        if (s.logGameDir == null && line.contains("--gameDir")) {
            Matcher m = Pattern.compile("--gameDir[, ]+\\s*([^,\\]\" ]+)").matcher(line);
            if (m.find()) {
                s.logGameDir = m.group(1);
            }
        }
        s.lastLine = line;
        s.lastLineWallMs = now;
        pushBounded(s.tail, line, 400);
        if (line.contains("[MITC]") || line.contains("[mitcd]")) {
            pushBounded(s.mitcLines, line, 400);
        }

        // 阶段
        for (int i = 0; i < STAGE_PATTERNS.length; i++) {
            if (s.stageSeen[i]) {
                continue;
            }
            for (String pat : STAGE_PATTERNS[i]) {
                if (line.contains(pat)) {
                    s.stageSeen[i] = true;
                    s.stageFirstMs[i] = now;
                    s.stageFirstLogTs[i] = logTs(line);
                    if (i > s.currentStage) {
                        s.currentStage = i;
                    }
                    break;
                }
            }
        }

        // 标记
        if (line.contains("Found mod file")) {
            s.modFiles++;
        }
        if (line.contains("Launching target 'forgeclient'")) {
            s.launchingTarget = true;
        }
        if (line.contains("Mod List:")) {
            s.modListSeen = true;
            s.parsingModList = true;
            s.modListCount = 0;
        } else if (s.parsingModList) {
            if (MOD_LIST_LINE_RE.matcher(line).matches()) {
                s.modListCount++;
            } else if (!line.isBlank() && !line.contains("Name Version (Mod Id)")) {
                s.parsingModList = false;
            }
        }
        if (line.contains("Compatibility level set to JAVA_21")) {
            s.mixinInit = true;
        }
        if (line.contains("Datafixer Bootstrap")) {
            s.datafixer = true;
        }
        if (line.contains("Backend library: LWJGL")) {
            s.backendLwjgl = true;
        }
        if (line.contains("Reloading ResourceManager")) {
            s.resourceReloadCount++;
        }
        if (line.contains("Caught error loading resourcepacks") || line.contains("removing all selected resourcepacks")) {
            if (!s.reloadError) {
                s.reloadError = true;
                s.reloadErrorLine = line.length() > 400 ? line.substring(0, 400) : line;
            }
            s.reloadTraceRemaining = 40;
        } else if (s.reloadTraceRemaining > 0) {
            if (s.reloadErrorTrace.size() < 60) {
                s.reloadErrorTrace.add(line.length() > 400 ? line.substring(0, 400) : line);
            }
            s.reloadTraceRemaining--;
        }
        if (line.contains("OpenAL initialized")) {
            s.openal = true;
        }
        if (line.contains("Sound engine started")) {
            s.soundStarted = true;
        }
        if (line.contains("ScreenCustomizationLayer registered: title_screen") || line.contains("RealmsAvailability")) {
            s.titleReached = true;
        }
        Matcher gt = GAME_TOOK_RE.matcher(line);
        if (gt.find()) {
            s.titleReached = true;
            try {
                s.gameTookSeconds = Double.parseDouble(gt.group(1).replace(",", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        if (line.contains("Preparing spawn area")) {
            s.inWorld = true;
        }

        // 等级统计
        if (line.contains("/WARN]") || line.contains(" WARN ")) {
            s.warnCount++;
        }
        boolean isError = line.contains("/ERROR]") || line.contains(" ERROR ") || line.contains("FATAL");
        if (isError) {
            s.errorCount++;
            if (s.errorSamples.size() < 300) {
                s.errorSamples.add(line.length() > 500 ? line.substring(0, 500) : line);
            }
        }

        // broken / 异常信号
        if (line.contains("Cowardly refusing")) {
            s.cowardlyCount++;
        }
        if (line.contains("Failed to create mod instance")) {
            s.brokenModState = true;
            s.failedModInstanceCount++;
            Matcher fm = MOD_FAIL_RE.matcher(line);
            String entry = line.length() > 300 ? line.substring(0, 300) : line;
            if (fm.find() && fm.group(1) != null && !s.modInstanceFailures.contains(fm.group(1))) {
                s.modInstanceFailures.add(fm.group(1));
            }
            if (s.initErrors.size() < 60 && !s.initErrors.contains(entry)) {
                s.initErrors.add(entry);
            }
        }
        if (line.contains("ExceptionInInitializerError")) {
            s.brokenModState = true;
            String entry = line.length() > 300 ? line.substring(0, 300) : line;
            if (s.initErrors.size() < 60 && !s.initErrors.contains(entry)) {
                s.initErrors.add(entry);
            }
        }
        if (line.contains("ModLoadingException") || line.contains("LoadingFailedException")) {
            s.brokenModState = true;
            String entry = line.length() > 300 ? line.substring(0, 300) : line;
            if (s.loadingExceptions.size() < 60 && !s.loadingExceptions.contains(entry)) {
                s.loadingExceptions.add(entry);
            }
        }
    }

    private static String logTs(String line) {
        Matcher m = TS_RE.matcher(line);
        return m.find() ? m.group(1) : "";
    }

    private static void pushBounded(Deque<String> dq, String value, int cap) {
        if (dq.size() >= cap) {
            dq.removeFirst();
        }
        dq.addLast(value.length() > 700 ? value.substring(0, 700) + "..." : value);
    }

    private static List<String> listMods() {
        List<String> out = new ArrayList<>();
        Path mods = gameDir.resolve("mods");
        if (!Files.isDirectory(mods)) {
            return out;
        }
        try (Stream<Path> s = Files.list(mods)) {
            s.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .map(p -> p.getFileName().toString()).sorted().forEach(out::add);
        } catch (IOException ignored) {
        }
        return out;
    }

    private static Set<String> listCrashReports() {
        Set<String> out = new HashSet<>();
        Path dir = gameDir.resolve("crash-reports");
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(Files::isRegularFile).forEach(p -> out.add(p.getFileName().toString()));
        } catch (IOException ignored) {
        }
        return out;
    }

    private static void scanCrashReports(Session s, long now) {
        Path dir = gameDir.resolve("crash-reports");
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> st = Files.list(dir)) {
            st.filter(Files::isRegularFile).forEach(p -> {
                String name = p.getFileName().toString();
                if (s.crashBefore.contains(name)) {
                    return;
                }
                try {
                    long mt = Files.getLastModifiedTime(p).toMillis();
                    if (mt >= s.startMs - 3000) {
                        s.crashReportsNew.add(name);
                    }
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    // ------------------------------------------------------------------ verdict

    private static String computeVerdict(Session s, long now) {
        if (s == null) {
            return "WAITING_FOR_GAME";
        }
        if (s.brokenModState) {
            return s.exited ? "EXITED_BROKEN" : "BROKEN_MOD_STATE";
        }
        if (!s.exited) {
            if (s.inWorld) {
                return "IN_WORLD";
            }
            if (s.titleReached) {
                return "AT_TITLE";
            }
            long age = lastProgressAgeMs(s, now);
            if (age > stallSeconds * 1000L && (s.logLines > 0 || now - s.startMs > stallSeconds * 1000L)) {
                return "STALLED";
            }
            if (s.currentStage <= 0 && s.logLines <= 1) {
                return "LAUNCHING";
            }
            return "LOADING";
        }
        if (s.titleReached) {
            return "EXITED_AFTER_TITLE";
        }
        return "EXITED_EARLY";
    }

    private static long lastProgressAgeMs(Session s, long now) {
        long last = s.lastLineWallMs > 0 ? s.lastLineWallMs : s.startMs;
        if (s.debugLogMtimeMs > last) {
            last = s.debugLogMtimeMs;
        }
        return Math.max(0, now - last);
    }

    private static String verdictReason(Session s, String verdict, long now) {
        return switch (verdict) {
            case "WAITING_FOR_GAME" -> "no minecraft process for this gameDir";
            case "BROKEN_MOD_STATE", "EXITED_BROKEN" -> "broken mod state signals detected (see issues)";
            case "AT_TITLE" -> "title screen reached";
            case "IN_WORLD" -> "world join detected";
            case "STALLED" -> "no new log lines for " + (lastProgressAgeMs(s, now) / 1000) + "s at stage "
                    + (s.currentStage >= 0 ? STAGE_NAMES[s.currentStage] : "waiting for log");
            case "EXITED_EARLY" -> "process exited before reaching title screen";
            case "EXITED_AFTER_TITLE" -> "process exited after reaching title screen";
            default -> s.currentStage >= 0 ? "log progressing at stage " + STAGE_NAMES[s.currentStage] : "waiting for first log lines";
        };
    }

    // ------------------------------------------------------------------ events

    private static void maybeEmitEvents(Session s, String verdict, long now) throws IOException {
        if (lastEventSessionStart != s.startMs) {
            lastEventSessionStart = s.startMs;
            appendEvent(now, s, "session_start", "{\"pid\":" + s.pid + "}");
        }
        if (s.currentStage != lastStageIdx && s.currentStage >= 0) {
            lastStageIdx = s.currentStage;
            appendEvent(now, s, "stage", "{\"index\":" + (s.currentStage + 1) + ",\"name\":" + q(STAGE_NAMES[s.currentStage])
                    + ",\"log_ts\":" + q(s.stageFirstLogTs[s.currentStage]) + "}");
        }
        if (!verdict.equals(lastVerdict)) {
            String from = lastVerdict;
            lastVerdict = verdict;
            appendEvent(now, s, "verdict", "{\"from\":" + q(from) + ",\"to\":" + q(verdict)
                    + ",\"reason\":" + q(verdictReason(s, verdict, now)) + "}");
        }
        if (s.brokenModState && !lastBroken) {
            lastBroken = true;
            appendEvent(now, s, "broken_mod_state", "{\"failed_mod_instances\":" + strArr(s.modInstanceFailures)
                    + ",\"cowardly_count\":" + s.cowardlyCount + "}");
        }
        if (s.exited && s.exitMs > 0 && lastExitEventSession != s.startMs) {
            lastExitEventSession = s.startMs;
            appendEvent(now, s, "session_end", "{\"exit_epoch_ms\":" + s.exitMs + ",\"verdict\":" + q(verdict) + "}");
        }
    }

    private static long lastExitEventSession = -1;

    private static void appendEvent(long now, Session s, String name, String payload) throws IOException {
        String line = "{\"at\":" + q(fmt(now)) + ",\"epoch_ms\":" + now + ",\"session\":" + q(s.id)
                + ",\"event\":" + q(name) + ",\"data\":" + payload + "}";
        Files.writeString(outDir.resolve("events.jsonl"), line + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    // ------------------------------------------------------------------ output: idle / status

    private static String buildIdleStatus() {
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"schema\":1,\"generator\":\"mitcd-watch\",\"version\":").append(q(VERSION));
        sb.append(",\"generated_at\":").append(q(fmt(now))).append(",\"epoch_ms\":").append(now);
        sb.append(",\"monitor\":{");
        sb.append("\"pid\":").append(ProcessHandle.current().pid());
        sb.append(",\"game_dir\":").append(q(gameDir.toString()));
        sb.append(",\"interval_ms\":").append(intervalMs);
        sb.append(",\"stall_seconds\":").append(stallSeconds);
        sb.append(",\"uptime_s\":").append((now - startMs) / 1000);
        sb.append(",\"no_process_check\":").append(noProcessCheck);
        sb.append('}');
        sb.append(",\"game_process\":{\"found\":false,\"alive\":false}");
        sb.append(",\"session\":null");
        sb.append(",\"verdict\":\"WAITING_FOR_GAME\",\"verdict_reason\":\"no minecraft process for this gameDir\"");
        sb.append(",\"files\":{");
        sb.append("\"latest_log_exists\":").append(Files.isRegularFile(gameDir.resolve("logs").resolve("latest.log")));
        sb.append(",\"mods_jar_count\":").append(listMods().size());
        sb.append(",\"crash_reports\":").append(strArr(listCrashReports()));
        sb.append("}}");
        return sb.toString();
    }

    private static void writeIdle() throws IOException {
        writeJsonAtomic(outDir.resolve("status.json"), buildIdleStatus());
    }

    private static void writeStatus(String verdict) throws IOException {
        writeJsonAtomic(outDir.resolve("status.json"), buildStatusJson());
    }

    private static void writeStatus(String verdict, boolean unused) throws IOException {
        writeStatus(verdict);
    }

    private static void writeStatusWithReason(String reason) throws IOException {
        writeJsonAtomic(outDir.resolve("status.json"), buildStatusJson());
    }

    private static String buildStatusJson() {
        long now = System.currentTimeMillis();
        Session s = session;
        String verdict = computeVerdict(s, now);
        StringBuilder sb = new StringBuilder(8192);
        sb.append('{');
        sb.append("\"schema\":1,\"generator\":\"mitcd-watch\",\"version\":").append(q(VERSION));
        sb.append(",\"generated_at\":").append(q(fmt(now))).append(",\"epoch_ms\":").append(now);
        // monitor
        sb.append(",\"monitor\":{\"pid\":").append(ProcessHandle.current().pid())
                .append(",\"game_dir\":").append(q(gameDir.toString()))
                .append(",\"interval_ms\":").append(intervalMs)
                .append(",\"stall_seconds\":").append(stallSeconds)
                .append(",\"uptime_s\":").append((now - startMs) / 1000)
                .append(",\"no_process_check\":").append(noProcessCheck)
                .append(",\"scan_count\":").append(scanCount)
                .append(",\"scan_age_ms\":").append(scanCacheMs == 0 ? -1 : (now - scanCacheMs))
                .append('}');
        // game process
        sb.append(",\"game_process\":{");
        sb.append("\"found\":").append(s.pid > 0 || noProcessCheck);
        sb.append(",\"alive\":").append(!s.exited && s.pidAlive);
        sb.append(",\"pid\":").append(s.pid);
        if (s.procStartEpochMs > 0) {
            sb.append(",\"start_time\":").append(q(fmt(s.procStartEpochMs)));
        } else {
            sb.append(",\"start_time\":null");
        }
        sb.append(",\"cpu_ms\":").append(s.cpuMs);
        sb.append(",\"memory_kb\":").append(s.memoryKb);
        sb.append(",\"main_class\":").append(q(s.mainClass == null ? "" : s.mainClass));
        sb.append(",\"xmx\":").append(s.xmx == null ? "null" : q(s.xmx));
        sb.append(",\"xms\":").append(s.xms == null ? "null" : q(s.xms));
        sb.append(",\"command_line_length\":").append(s.commandLine == null ? 0 : s.commandLine.length());
        sb.append(",\"jvm_args_relevant\":").append(strArr(limit(s.jvmArgs, 80)));
        sb.append(",\"game_args\":").append(strArr(limit(s.gameArgs, 60)));
        sb.append('}');
        // session
        sb.append(",\"session\":{");
        sb.append("\"id\":").append(q(s.id));
        sb.append(",\"started_at\":").append(q(fmt(s.startMs)));
        sb.append(",\"started_epoch_ms\":").append(s.startMs);
        sb.append(",\"elapsed_s\":").append((now - s.startMs) / 1000);
        sb.append(",\"exited\":").append(s.exited);
        sb.append(",\"exit_epoch_ms\":").append(s.exitMs > 0 ? s.exitMs : "null");
        sb.append(",\"exit_reason\":").append(q(s.exitReason == null ? "" : s.exitReason));
        sb.append('}');
        sb.append(",\"verdict\":").append(q(verdict));
        sb.append(",\"verdict_reason\":").append(q(verdictReason(s, verdict, now)));
        // stage
        sb.append(",\"stage\":{");
        sb.append("\"current_index\":").append(s.currentStage >= 0 ? s.currentStage + 1 : 0);
        sb.append(",\"current_name\":").append(s.currentStage >= 0 ? q(STAGE_NAMES[s.currentStage]) : "null");
        sb.append(",\"title_reached\":").append(s.titleReached);
        sb.append(",\"in_world\":").append(s.inWorld);
        sb.append(",\"stages\":[");
        for (int i = 0; i < STAGE_NAMES.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"index\":").append(i + 1)
                    .append(",\"name\":").append(q(STAGE_NAMES[i]))
                    .append(",\"seen\":").append(s.stageSeen[i]);
            if (s.stageSeen[i]) {
                sb.append(",\"first_wall_at\":").append(q(fmt(s.stageFirstMs[i])))
                        .append(",\"first_wall_epoch_ms\":").append(s.stageFirstMs[i])
                        .append(",\"first_log_ts\":").append(q(s.stageFirstLogTs[i]))
                        .append(",\"wall_offset_ms\":").append(s.stageFirstMs[i] - s.startMs);
            }
            sb.append('}');
        }
        sb.append("]}");
        // progress
        sb.append(",\"progress\":{");
        sb.append("\"log_lines\":").append(s.logLines);
        sb.append(",\"last_line\":").append(q(s.lastLine));
        sb.append(",\"last_line_age_s\":").append((now - (s.lastLineWallMs > 0 ? s.lastLineWallMs : s.startMs)) / 1000);
        sb.append(",\"last_line_wall_at\":").append(s.lastLineWallMs > 0 ? q(fmt(s.lastLineWallMs)) : "null");
        sb.append(",\"last_log_bytes\":").append(s.lastLogSize);
        sb.append(",\"last_log_mtime_age_s\":").append(s.lastLogMtimeMs > 0 ? (now - s.lastLogMtimeMs) / 1000 : -1);
        sb.append(",\"debug_log_mtime_age_s\":").append(s.debugLogMtimeMs > 0 ? (now - s.debugLogMtimeMs) / 1000 : -1);
        sb.append(",\"progress_age_s\":").append(lastProgressAgeMs(s, now) / 1000);
        sb.append(",\"waiting_for_fresh_log\":").append(s.logStaleWaited && !s.freshLogConfirmed);
        sb.append(",\"stall\":").append("STALLED".equals(verdict));
        sb.append(",\"stall_threshold_s\":").append(stallSeconds);
        sb.append(",\"log_game_dir\":").append(s.logGameDir == null ? "null" : q(s.logGameDir));
        sb.append('}');
        // options 守卫
        sb.append(",\"options\":{");
        sb.append("\"reload_error\":").append(s.reloadError);
        sb.append(",\"reload_error_line\":").append(q(s.reloadErrorLine == null ? "" : s.reloadErrorLine));
        sb.append(",\"restored\":").append(s.optionsRestored);
        sb.append(",\"restore_note\":").append(q(s.optionsRestoreNote == null ? "" : s.optionsRestoreNote));
        sb.append('}');
        // markers
        sb.append(",\"markers\":{");
        sb.append("\"found_mod_files\":").append(s.modFiles);
        sb.append(",\"mod_list_seen\":").append(s.modListSeen);
        sb.append(",\"mod_list_count\":").append(s.modListCount);
        sb.append(",\"launching_target_forgeclient\":").append(s.launchingTarget);
        sb.append(",\"mixin_init\":").append(s.mixinInit);
        sb.append(",\"datafixer\":").append(s.datafixer);
        sb.append(",\"backend_lwjgl\":").append(s.backendLwjgl);
        sb.append(",\"resource_reload_count\":").append(s.resourceReloadCount);
        sb.append(",\"openal\":").append(s.openal);
        sb.append(",\"sound_engine_started\":").append(s.soundStarted);
        sb.append(",\"title_screen\":").append(s.titleReached);
        sb.append(",\"in_world\":").append(s.inWorld);
        sb.append(",\"game_took_seconds\":").append(s.gameTookSeconds == null ? "null" : s.gameTookSeconds);
        sb.append('}');
        // issues
        sb.append(",\"issues\":{");
        sb.append("\"broken_mod_state\":").append(s.brokenModState);
        sb.append(",\"mod_instance_failures\":").append(strArr(s.modInstanceFailures));
        sb.append(",\"failed_mod_instance_count\":").append(s.failedModInstanceCount);
        sb.append(",\"init_errors\":").append(strArr(s.initErrors));
        sb.append(",\"loading_exceptions\":").append(strArr(s.loadingExceptions));
        sb.append(",\"cowardly_count\":").append(s.cowardlyCount);
        sb.append(",\"error_count\":").append(s.errorCount);
        sb.append(",\"warn_count\":").append(s.warnCount);
        sb.append(",\"error_samples\":").append(strArr(limit(s.errorSamples, 80)));
        sb.append(",\"crash_reports_new\":").append(strArr(new ArrayList<>(s.crashReportsNew)));
        sb.append('}');
        // tail / mitc lines
        sb.append(",\"tail\":").append(strArr(tailList(s, maxTailStatus)));
        sb.append(",\"mitc_lines\":").append(strArr(tailList(s.mitcLines, 100)));
        // files
        sb.append(",\"files\":{");
        sb.append("\"mods_jar_count\":").append(s.modsAtStart.size());
        sb.append(",\"mods_jar_names\":").append(strArr(s.modsAtStart));
        sb.append(",\"debug_log_bytes\":").append(safeSize(gameDir.resolve("logs").resolve("debug.log")));
        sb.append(",\"debug_log_mtime_age_s\":").append(safeAge(gameDir.resolve("logs").resolve("debug.log"), now));
        sb.append(",\"stderr_stream_bytes\":").append(safeSize(gameDir.resolve("logs").resolve("stderr_stream.log")));
        sb.append(",\"crash_reports_new\":").append(strArr(new ArrayList<>(s.crashReportsNew)));
        sb.append('}');
        sb.append('}');
        return sb.toString();
    }

    private static List<String> tailList(Session s, int n) {
        List<String> all = new ArrayList<>(s.tail);
        if (all.size() <= n) {
            return all;
        }
        return all.subList(all.size() - n, all.size());
    }

    private static List<String> tailList(Deque<String> dq, int n) {
        List<String> all = new ArrayList<>(dq);
        if (all.size() <= n) {
            return all;
        }
        return all.subList(all.size() - n, all.size());
    }

    private static List<String> limit(List<String> in, int n) {
        return in.size() <= n ? in : in.subList(0, n);
    }

    private static long safeSize(Path p) {
        try {
            return Files.isRegularFile(p) ? Files.size(p) : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    private static long safeAge(Path p, long now) {
        try {
            return Files.isRegularFile(p) ? (now - Files.getLastModifiedTime(p).toMillis()) / 1000 : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ finalize

    private static void finalizeSession() {
        if (session == null) {
            return;
        }
        Session s = session;
        try {
            long now = System.currentTimeMillis();
            try {
                readNewLog(s, now);
            } catch (Throwable ignored) {
            }
            try {
                restoreOptionsIfWiped(s);
            } catch (Throwable t) {
                log("options restore failed: " + t);
            }
            String status = buildStatusJson();
            String finalJson = status.substring(0, status.length() - 1)
                    + ",\"final\":true,\"finalized_at\":" + q(fmt(now))
                    + ",\"finalize_epoch_ms\":" + now
                    + ",\"complete_errors\":" + strArr(s.errorSamples)
                    + ",\"complete_reload_error_trace\":" + strArr(s.reloadErrorTrace)
                    + ",\"complete_mitc_lines\":" + strArr(new ArrayList<>(s.mitcLines))
                    + ",\"complete_tail\":" + strArr(new ArrayList<>(s.tail))
                    + "}";
            writeJsonAtomic(outDir.resolve("final-" + s.id + ".json"), finalJson);
            writeJsonAtomic(outDir.resolve("final-latest.json"), finalJson);
            log("session finalized id=" + s.id + " verdict=" + computeVerdict(s, now)
                    + " elapsedS=" + (s.exitMs > 0 ? (s.exitMs - s.startMs) / 1000 : (now - s.startMs) / 1000));
        } catch (Throwable t) {
            log("finalize failed: " + t);
        }
    }

    // ------------------------------------------------------------------ options guard

    /**
     * 资源重载失败时原版会把 options.txt 的 resourcePacks 清空并写回（卡 MOJANG 的直接副作用）。
     * 这里在会话结束后检测：若本次日志出现 "Caught error loading resourcepacks" 且当前 options.txt
     * 的玩家资源包比启动前快照少，就把 resourcePacks / incompatibleResourcePacks 两行按启动前快照手术式恢复
     * （其余设置保持现行文件中玩家本局的改动）。
     */
    private static void restoreOptionsIfWiped(Session s) {
        if (!s.reloadError) {
            return;
        }
        Path hist = gameDir.resolve("mitcd").resolve("options-history");
        Path prelaunch = hist.resolve("prelaunch.txt");
        Path options = gameDir.resolve("options.txt");
        if (!Files.isRegularFile(prelaunch) || !Files.isRegularFile(options)) {
            s.optionsRestoreNote = "skip: snapshot or options missing";
            log("options guard: " + s.optionsRestoreNote);
            return;
        }
        try {
            long snapMtime = Files.getLastModifiedTime(prelaunch).toMillis();
            if (snapMtime < s.startMs - 600_000L || snapMtime > System.currentTimeMillis() + 60_000L) {
                s.optionsRestoreNote = "skip: stale snapshot mtime=" + snapMtime + " sessionStart=" + s.startMs;
                log("options guard: " + s.optionsRestoreNote);
                return;
            }
            String snap = Files.readString(prelaunch, StandardCharsets.UTF_8);
            String cur = Files.readString(options, StandardCharsets.UTF_8);
            String snapPacks = findLineStartingWith(snap, "resourcePacks:");
            String curPacks = findLineStartingWith(cur, "resourcePacks:");
            if (snapPacks == null || curPacks == null) {
                s.optionsRestoreNote = "skip: resourcePacks line not found";
                log("options guard: " + s.optionsRestoreNote);
                return;
            }
            int snapUser = countOccurrences(snapPacks, "\"file/");
            int curUser = countOccurrences(curPacks, "\"file/");
            if (snapUser <= curUser) {
                s.optionsRestoreNote = "noop: user packs not lost (snapshot=" + snapUser + " current=" + curUser + ")";
                log("options guard: " + s.optionsRestoreNote);
                return;
            }
            String updated = replaceLineStartingWith(cur, "resourcePacks:", snapPacks);
            String snapInc = findLineStartingWith(snap, "incompatibleResourcePacks:");
            if (snapInc != null) {
                updated = replaceLineStartingWith(updated, "incompatibleResourcePacks:", snapInc);
            }
            if (updated.equals(cur)) {
                s.optionsRestoreNote = "noop: unchanged";
                return;
            }
            Files.writeString(options, updated, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            s.optionsRestored = true;
            s.optionsRestoreNote = "restored user packs " + curUser + " -> " + snapUser;
            log("options guard: " + s.optionsRestoreNote);
            appendEvent(System.currentTimeMillis(), s, "options_restored",
                    "{\"user_packs_before\":" + curUser + ",\"user_packs_after\":" + snapUser + "}");
        } catch (IOException e) {
            s.optionsRestoreNote = "error: " + e;
            log("options guard: " + s.optionsRestoreNote);
        }
    }

    private static String findLineStartingWith(String content, String prefix) {
        for (String raw : content.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            if (line.startsWith(prefix)) {
                return line;
            }
        }
        return null;
    }

    private static String replaceLineStartingWith(String content, String prefix, String replacement) {
        String sep = content.contains("\r\n") ? "\r\n" : "\n";
        String[] raw = content.split("\n", -1);
        StringBuilder sb = new StringBuilder(content.length() + 64);
        boolean done = false;
        for (int i = 0; i < raw.length; i++) {
            String chunk = raw[i];
            boolean hadCr = chunk.endsWith("\r");
            String body = hadCr ? chunk.substring(0, chunk.length() - 1) : chunk;
            String eol = (i == raw.length - 1) ? "" : sep;
            if (!done && body.startsWith(prefix)) {
                sb.append(replacement).append(eol);
                done = true;
            } else {
                sb.append(chunk).append(eol);
            }
        }
        return sb.toString();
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

    // ------------------------------------------------------------------ util

    private static void writeJsonAtomic(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String fmt(long epochMs) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.systemDefault()).format(TS);
    }

    private static String q(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String strArr(Collection<String> list) {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        int idx = 0;
        for (String item : list) {
            if (idx++ > 0) {
                sb.append(',');
            }
            sb.append(q(item));
        }
        sb.append(']');
        return sb.toString();
    }

    private static void log(String msg) {
        try {
            if (outDir == null) {
                System.err.println("[mitcd-watch] " + msg);
                return;
            }
            Files.createDirectories(outDir);
            String line = "[" + fmt(System.currentTimeMillis()) + "] [" + ProcessHandle.current().pid() + "] " + msg + "\n";
            Files.writeString(outDir.resolve("watch.log"), line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ignored) {
        }
    }
}
