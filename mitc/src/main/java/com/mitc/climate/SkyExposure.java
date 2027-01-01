package com.mitc.climate;

import com.mitc.config.MitcConfig;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 天空暴露 / 密闭空间判定（替代单纯的头顶方块或 {@code level.canSeeSky} 原地检查）。
 *
 * <p>语义：从给定位置出发，在可通气的空间里做有界 6 邻域洪泛（空气、无碰撞且非液体的方块视为可通气，
 * 水/岩浆、实心墙、关闭的门、未加载区块视为阻断）；只要洪泛能到达任意一个 {@code canSeeSky} 为真的格子，
 * 就认为该位置「在地表 / 与天空连通」；洪泛在预算内耗尽仍未到达天空，则判定为「密闭空间」。
 * 这样能正确处理：悬崖下的凹洞（侧向开口→暴露）、树荫/屋檐下（相邻空气连通天空→暴露）、
 * 有顶但侧面敞开的棚子（暴露）、带门房间 / 洞穴 / 地道 / 水下（密闭）。</p>
 *
 * <p>性能：直接头顶可见天空走快速路径（O(1)）；其余情况洪泛上限默认
 * {@value #DEFAULT_MAX_RADIUS} 格半径、{@value #DEFAULT_MAX_VISITED} 格、缓存
 * {@value #DEFAULT_CACHE_TTL_TICKS} tick，均由 {@code [climate]} 配置项
 * {@code enclosure_scan_radius / enclosure_max_visited / enclosure_cache_ticks} 控制。
 * 未加载区块不读取、视作阻断，绝不触发区块加载。</p>
 */
public final class SkyExposure {
    private SkyExposure() {
    }

    /** 洪泛最大半径默认值（格，欧氏距离）；实际取配置 enclosure_scan_radius。 */
    public static final double DEFAULT_MAX_RADIUS = 20.0;
    /** 洪泛最多访问格子数默认值；实际取配置 enclosure_max_visited。 */
    public static final int DEFAULT_MAX_VISITED = 2048;
    /** 判定结果缓存默认时长（tick）；实际取配置 enclosure_cache_ticks。 */
    public static final long DEFAULT_CACHE_TTL_TICKS = 40L;
    private static final int MAX_CACHE_ENTRIES = 4096;

    private record CacheKey(ResourceLocation dimension, long pos) {
    }

    private record Entry(boolean exposed, long expiresAt) {
    }

    private static final ConcurrentHashMap<CacheKey, Entry> CACHE = new ConcurrentHashMap<>();

    /** 给定位置是否与天空连通（即处于地表 / 非密闭空间）。 */
    public static boolean isExposedToSky(Level level, BlockPos origin) {
        if (level == null || origin == null || !level.isLoaded(origin)) {
            return false;
        }
        // 快速路径：正上方无遮挡
        if (level.canSeeSky(origin)) {
            return true;
        }
        long now = level.getGameTime();
        long ttl = MitcConfig.CLIMATE_ENCLOSURE_CACHE_TICKS.get();
        CacheKey key = new CacheKey(level.dimension().location(), origin.asLong());
        if (ttl > 0) {
            Entry cached = CACHE.get(key);
            if (cached != null && cached.expiresAt > now) {
                return cached.exposed;
            }
        }
        boolean exposed = floodToSky(level, origin);
        if (ttl > 0) {
            if (CACHE.size() > MAX_CACHE_ENTRIES) {
                CACHE.clear();
            }
            CACHE.put(key, new Entry(exposed, now + ttl));
        }
        return exposed;
    }

    /** 给定位置是否处于密闭空间（与天空不连通）。 */
    public static boolean isEnclosed(Level level, BlockPos origin) {
        return !isExposedToSky(level, origin);
    }

    /** 玩家（以脚部方块位置代表其所在空间）是否在地表 / 与天空连通的开放空间。 */
    public static boolean isPlayerOnSurface(Player player) {
        return player != null && isExposedToSky(player.level(), player.blockPosition());
    }

    /** 清空判定缓存（换维度/重载世界时可选调用）。 */
    public static void clearCache() {
        CACHE.clear();
    }

    // ------------------------------------------------------------------ flood fill

    private static boolean floodToSky(Level level, BlockPos origin) {
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        double radius = MitcConfig.CLIMATE_ENCLOSURE_RADIUS.get();
        double maxDistSq = radius * radius;
        int maxVisited = MitcConfig.CLIMATE_ENCLOSURE_MAX_VISITED.get();

        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        HashSet<Long> visited = new HashSet<>();
        visited.add(origin.asLong());
        queue.add(origin.immutable());
        int visitedCount = 0;

        while (!queue.isEmpty() && visitedCount < maxVisited) {
            BlockPos p = queue.poll();
            visitedCount++;
            for (Direction dir : Direction.values()) {
                BlockPos n = p.relative(dir);
                if (n.getY() < minY || n.getY() >= maxY) {
                    continue;
                }
                double dx = n.getX() - origin.getX();
                double dy = n.getY() - origin.getY();
                double dz = n.getZ() - origin.getZ();
                if (dx * dx + dy * dy + dz * dz > maxDistSq) {
                    continue;
                }
                if (!level.isLoaded(n)) {
                    // 不读取未加载区块（避免触发区块生成/加载），视作阻断
                    continue;
                }
                if (!visited.add(n.asLong())) {
                    continue;
                }
                if (!isAirExchangeOpen(level, n)) {
                    continue;
                }
                if (level.canSeeSky(n)) {
                    return true;
                }
                queue.add(n);
            }
        }
        return false;
    }

    /** 该格是否允许空气交换（可通气）：空气、或无碰撞且非液体的方块；液体/实心/关闭的门等视为阻断。 */
    private static boolean isAirExchangeOpen(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return true;
        }
        if (!state.getFluidState().isEmpty()) {
            // 水/岩浆等流体视为阻断（水下按遮蔽处理）
            return false;
        }
        return state.getCollisionShape(level, pos).isEmpty();
    }
}
