package com.mitc.client;

import com.mitc.net.ThrusterPayload;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * 客户端推进器光效（推进羽流粒子）。
 *
 * <p>由 {@link ThrusterPayload} 驱动：服务端只告诉客户端「哪里的推进器（中心坐标）、喷口朝向、
 * 结构边长、是否点亮」；粒子在本机生成（方向速度可控，服务端原版 {@code sendParticles} 做不到定向喷射）。
 * 光效本体分两层：</p>
 * <ul>
 *   <li>方块层：整个结构切到 {@code active=true} 的发光模型（见 blockstate / {@code engine_thruster_active}）；
 *   <li>粒子层：本类在喷口面（沿朝向偏移 {@code r + 0.62} 格）按尺寸喷出蓝白离子羽流，
 *       尺寸越大喷口面积越大、粒子越多（每 tick {@code 1 + size} 颗）。</li>
 * </ul>
 */
public final class ClientThruster {
    /** 超过这个 tick 数没收到 keepalive 就丢弃（服务端 10 tick 发一次）。 */
    private static final long ENTRY_TTL_TICKS = 60L;
    /** 超过该距离的推进器不再生成粒子（客户端本地粒子在远处也没意义）。 */
    private static final double MAX_PARTICLE_DISTANCE = 160.0;

    private static final Map<Long, Entry> ENTRIES = new HashMap<>();
    private static long clientTicks;

    private ClientThruster() {
    }

    private static final class Entry {
        final BlockPos pos;
        final Direction facing;
        final int size;
        boolean active;
        long expireAt;

        Entry(BlockPos pos, Direction facing, int size, boolean active, long expireAt) {
            this.pos = pos;
            this.facing = facing;
            this.size = size;
            this.active = active;
            this.expireAt = expireAt;
        }
    }

    public static void onPayload(ThrusterPayload p) {
        BlockPos pos = BlockPos.of(p.pos());
        Direction dir = Direction.from3DDataValue(p.facing());
        Entry e = new Entry(pos, dir, p.size(), p.active(), clientTicks + ENTRY_TTL_TICKS);
        ENTRIES.put(p.pos(), e);
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        tick();
    }

    static void tick() {
        clientTicks++;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            if (!ENTRIES.isEmpty()) {
                ENTRIES.clear();
            }
            return;
        }
        if (clientTicks % 20L == 0L) {
            ENTRIES.values().removeIf(e -> e.expireAt < clientTicks);
        }
        if (ENTRIES.isEmpty() || mc.player == null) {
            return;
        }
        Vec3 eye = mc.player.position();
        RandomSource rand = level.getRandom();
        boolean any = false;
        for (Entry e : ENTRIES.values()) {
            if (!e.active) {
                continue;
            }
            if (Vec3.atCenterOf(e.pos).distanceToSqr(eye) > MAX_PARTICLE_DISTANCE * MAX_PARTICLE_DISTANCE) {
                continue;
            }
            spawnPlume(level, e, rand);
            any = true;
        }
        if (!any) {
            return;
        }
    }

    private static void spawnPlume(ClientLevel level, Entry e, RandomSource rand) {
        int r = (e.size - 1) / 2;
        Direction f = e.facing;
        Vec3 c = Vec3.atCenterOf(e.pos);
        Vec3 n = new Vec3(f.getStepX(), f.getStepY(), f.getStepZ());
        Vec3 u;
        Vec3 v;
        if (f.getAxis() == Direction.Axis.Y) {
            u = new Vec3(1.0, 0.0, 0.0);
            v = new Vec3(0.0, 0.0, 1.0);
        } else if (f.getAxis() == Direction.Axis.X) {
            u = new Vec3(0.0, 1.0, 0.0);
            v = new Vec3(0.0, 0.0, 1.0);
        } else {
            u = new Vec3(1.0, 0.0, 0.0);
            v = new Vec3(0.0, 1.0, 0.0);
        }
        double plane = r + 0.62;
        double spread = r + 0.55;
        int count = 1 + e.size;
        for (int i = 0; i < count; i++) {
            double a = (rand.nextDouble() - 0.5) * 2.0 * spread;
            double b = (rand.nextDouble() - 0.5) * 2.0 * spread;
            double off = plane + rand.nextDouble() * 0.45;
            double x = c.x + n.x * off + u.x * a + v.x * b;
            double y = c.y + n.y * off + u.y * a + v.y * b;
            double z = c.z + n.z * off + u.z * a + v.z * b;
            double sp = 0.65 + rand.nextDouble() * 0.7;
            double jx = (rand.nextDouble() - 0.5) * 0.22;
            double jy = (rand.nextDouble() - 0.5) * 0.22;
            double vx = n.x * sp + u.x * jx + v.x * jy;
            double vy = n.y * sp + u.y * jx + v.y * jy;
            double vz = n.z * sp + u.z * jx + v.z * jy;
            double roll = rand.nextDouble();
            ParticleOptions type;
            if (roll < 0.58) {
                type = ParticleTypes.SOUL_FIRE_FLAME;
            } else if (roll < 0.84) {
                type = ParticleTypes.END_ROD;
            } else {
                type = ParticleTypes.ELECTRIC_SPARK;
            }
            level.addParticle(type, x, y, z, vx, vy, vz);
        }
        // 喷口中心偶尔来一颗高亮核心火花
        if (rand.nextFloat() < 0.5f) {
            double sp = 1.6 + rand.nextDouble() * 0.8;
            level.addParticle(ParticleTypes.END_ROD,
                    c.x + n.x * (plane + 0.1), c.y + n.y * (plane + 0.1), c.z + n.z * (plane + 0.1),
                    n.x * sp, n.y * sp, n.z * sp);
        }
    }

    public static void reset() {
        ENTRIES.clear();
        clientTicks = 0L;
    }
}
