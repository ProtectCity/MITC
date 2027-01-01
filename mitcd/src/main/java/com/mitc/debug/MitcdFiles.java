package com.mitc.debug;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.neoforged.fml.loading.FMLPaths;

/** 调试输出文件读写：统一落在 {@code <gameDir>/mitcd/} 下。 */
public final class MitcdFiles {
    private MitcdFiles() {
    }

    public static Path dir() {
        return FMLPaths.GAMEDIR.get().resolve(Mitcd.SHORT);
    }

    /** 写入（覆盖）{@code mitcd/<name>}，返回绝对路径。 */
    public static Path write(String name, String content) throws IOException {
        Path d = dir();
        Files.createDirectories(d);
        Path p = d.resolve(name);
        Files.writeString(p, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        return p;
    }

    /** 向 {@code mitcd/<name>} 追加一行（UTF-8，自动补换行）。 */
    public static void appendLine(String name, String line) throws IOException {
        Path d = dir();
        Files.createDirectories(d);
        Path p = d.resolve(name);
        Files.writeString(p, line + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
    }
}
