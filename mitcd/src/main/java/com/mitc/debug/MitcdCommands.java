package com.mitc.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/**
 * {@code /mitcd} 调试命令（权限等级 2）。输出全部为单行 JSON（面向机器解析）。
 *
 * <pre>
 * /mitcd dump [label]     写完整快照到 mitcd/latest.json 与 mitcd/dump-&lt;label|时间戳&gt;.json
 * /mitcd state|instances|world|players|climate|config|mods|meta|history|log
 * /mitcd log [lines]      最近 N 条含 MITC/mitcd 的日志（默认 200，最大 400）
 * /mitcd sections         列出全部可用段名
 * </pre>
 */
public final class MitcdCommands {
    private static final String[] SECTIONS = {"meta", "state", "instances", "world", "players", "climate", "config", "mods", "history", "log"};

    private MitcdCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mitcd")
                .requires(src -> src.hasPermission(2))
                .executes(ctx -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("ok", true);
                    o.addProperty("hint", "use /mitcd dump or /mitcd <section>");
                    JsonArray arr = new JsonArray();
                    for (String s : SECTIONS) {
                        arr.add(s);
                    }
                    o.add("sections", arr);
                    return reply(ctx.getSource(), MitcdDump.gson().toJson(o));
                })
                .then(Commands.literal("dump")
                        .executes(ctx -> dump(ctx.getSource(), null))
                        .then(Commands.argument("label", StringArgumentType.word())
                                .executes(ctx -> dump(ctx.getSource(), StringArgumentType.getString(ctx, "label")))))
                .then(Commands.literal("log")
                        .executes(ctx -> log(ctx.getSource(), 200))
                        .then(Commands.argument("lines", IntegerArgumentType.integer(1, 400))
                                .executes(ctx -> log(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "lines")))))
                .then(Commands.literal("meta").executes(ctx -> section(ctx.getSource(), "meta")))
                .then(Commands.literal("state").executes(ctx -> section(ctx.getSource(), "state")))
                .then(Commands.literal("instances").executes(ctx -> section(ctx.getSource(), "instances")))
                .then(Commands.literal("world").executes(ctx -> section(ctx.getSource(), "world")))
                .then(Commands.literal("players").executes(ctx -> section(ctx.getSource(), "players")))
                .then(Commands.literal("climate").executes(ctx -> section(ctx.getSource(), "climate")))
                .then(Commands.literal("config").executes(ctx -> section(ctx.getSource(), "config")))
                .then(Commands.literal("mods").executes(ctx -> section(ctx.getSource(), "mods")))
                .then(Commands.literal("history").executes(ctx -> section(ctx.getSource(), "history")))
                .then(Commands.literal("sections").executes(ctx -> {
                    JsonArray arr = new JsonArray();
                    for (String s : SECTIONS) {
                        arr.add(s);
                    }
                    return reply(ctx.getSource(), arr.toString());
                })));
    }

    private static int reply(CommandSourceStack src, String json) {
        src.sendSuccess(() -> Component.literal(json), false);
        return 1;
    }

    private static int section(CommandSourceStack src, String name) {
        try {
            JsonObject o = MitcdDump.section(src.getServer(), name);
            return reply(src, o == null ? "{\"ok\":false,\"error\":\"unknown section\"}" : MitcdDump.gson().toJson(o));
        } catch (Throwable t) {
            JsonObject err = new JsonObject();
            err.addProperty("ok", false);
            err.addProperty("error", t.toString());
            return reply(src, err.toString());
        }
    }

    private static int log(CommandSourceStack src, int lines) {
        try {
            return reply(src, MitcdDump.gson().toJson(MitcdDump.mitcLog(lines)));
        } catch (Throwable t) {
            JsonObject err = new JsonObject();
            err.addProperty("ok", false);
            err.addProperty("error", t.toString());
            return reply(src, err.toString());
        }
    }

    private static int dump(CommandSourceStack src, String label) {
        MinecraftServer server = src.getServer();
        try {
            String json = MitcdDump.snapshot(server).toString();
            String safeLabel = sanitize(label);
            String name = "dump-" + (safeLabel == null
                    ? DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now()) + ".json"
                    : safeLabel + ".json");
            Path p = MitcdFiles.write(name, json);
            Path latest = MitcdFiles.write("latest.json", json);
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            o.addProperty("file", p.toString());
            o.addProperty("latest", latest.toString());
            o.addProperty("bytes", Files.size(p));
            o.addProperty("label", safeLabel == null ? (String) null : safeLabel);
            o.addProperty("sections", "meta,state,instances,world,players,climate,config,history,log");
            Mitcd.LOGGER.info("[mitcd] dump written: {} ({} bytes)", p, Files.size(p));
            return reply(src, o.toString());
        } catch (Throwable t) {
            Mitcd.LOGGER.error("[mitcd] dump failed", t);
            JsonObject err = new JsonObject();
            err.addProperty("ok", false);
            err.addProperty("error", t.toString());
            return reply(src, err.toString());
        }
    }

    /** 丢弃 UTF-8 非法字符并限制为字母数字、下划线、连字符、点，避免路径穿越。 */
    private static String sanitize(String label) {
        if (label == null || label.isBlank()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < label.length() && sb.length() < 48; i++) {
            char c = label.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
