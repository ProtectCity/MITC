package com.mitc.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * mitc 通用配置（COMMON，随存档写入 serverconfig/mitc-common.toml）。
 *
 * <p>数值默认值来自数值原型 v1（{@code K:/MITC/mitc/tools/numeric_prototype.py}）。
 * 所有阈值都在每日结算时重新读取，改配置后下一天结算即生效（世界已开始运行也无需重载）。</p>
 */
public final class MitcConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    // ---- 运动学 ----
    public static final ModConfigSpec.DoubleValue M_SURVIVE;
    public static final ModConfigSpec.DoubleValue M_TARGET;
    public static final ModConfigSpec.DoubleValue A;
    public static final ModConfigSpec.DoubleValue B;

    // ---- 发动机四档 ----
    public static final ModConfigSpec.DoubleValue[] TIER_STABLE = new ModConfigSpec.DoubleValue[4];
    public static final ModConfigSpec.DoubleValue[] TIER_DRIVE = new ModConfigSpec.DoubleValue[4];

    // ---- 时间轴 ----
    public static final ModConfigSpec.IntValue FLASH_DAY;
    public static final ModConfigSpec.IntValue DEADLINE_DAY;
    public static final ModConfigSpec.IntValue OVERLOAD_LAST_DAY;
    public static final ModConfigSpec.IntValue EXPLOSION_FIRST_DAY;
    public static final ModConfigSpec.IntValue EXPLOSION_MAX_DELAY;

    // ---- 氦闪演出（设计 2.2 / 计划 B3+B4，单位 tick）----
    public static final ModConfigSpec.IntValue FLASH_GROW_TICKS;
    public static final ModConfigSpec.IntValue FLASH_PEAK_TICKS;
    public static final ModConfigSpec.IntValue FLASH_SHRINK_TICKS;
    public static final ModConfigSpec.IntValue FLASH_WHITE_TICKS;

    // ---- 温度 ----
    public static final ModConfigSpec.DoubleValue T_BASE;
    public static final ModConfigSpec.DoubleValue STAGE_D1;
    public static final ModConfigSpec.DoubleValue STAGE_ALPHA;
    public static final ModConfigSpec.DoubleValue K1;
    public static final ModConfigSpec.DoubleValue K2;
    public static final ModConfigSpec.DoubleValue K3;
    public static final ModConfigSpec.DoubleValue T_FLASH_BASE;
    public static final ModConfigSpec.DoubleValue T_NORMAL;
    public static final ModConfigSpec.DoubleValue R_APPROACH;
    public static final ModConfigSpec.DoubleValue T_COLD_FLOOR;
    public static final ModConfigSpec.IntValue T_COLD_DESCENT_DAYS;

    // ---- 气候层（mitc × Advanced Weather × ColdSweat）----
    public static final ModConfigSpec.BooleanValue CLIMATE_ENABLED;
    public static final ModConfigSpec.BooleanValue CLIMATE_ASTRO_ENABLED;
    public static final ModConfigSpec.BooleanValue CLIMATE_APPARENT_ENABLED;
    public static final ModConfigSpec.DoubleValue CLIMATE_DIURNAL_C;
    public static final ModConfigSpec.DoubleValue CLIMATE_LAPSE_C_PER_BLOCK;
    public static final ModConfigSpec.IntValue CLIMATE_SEA_LEVEL;
    public static final ModConfigSpec.DoubleValue CLIMATE_SHELTER_FACTOR;
    public static final ModConfigSpec.DoubleValue CLIMATE_WEATHER_SHELTER_FACTOR;
    public static final ModConfigSpec.DoubleValue CLIMATE_ENCLOSURE_RADIUS;
    public static final ModConfigSpec.IntValue CLIMATE_ENCLOSURE_MAX_VISITED;
    public static final ModConfigSpec.IntValue CLIMATE_ENCLOSURE_CACHE_TICKS;
    public static final ModConfigSpec.DoubleValue CLIMATE_BIOME_REF_C;
    public static final ModConfigSpec.DoubleValue CLIMATE_MIN_C;
    public static final ModConfigSpec.DoubleValue CLIMATE_MAX_C;
    public static final ModConfigSpec.BooleanValue CLIMATE_ENGINE_HEAT_ENABLED;
    public static final ModConfigSpec.DoubleValue CLIMATE_ENGINE_HEAT_RADIUS;
    public static final ModConfigSpec.DoubleValue CLIMATE_ENGINE_HEAT_T1_C;

    // ---- 控制会话（CC 程序，设计 3.4.1）----
    public static final ModConfigSpec.IntValue ENGINE_LEASE_TICKS;
    public static final ModConfigSpec.IntValue ENGINE_GRACE_TICKS;

    // ---- 推进器（engine_thruster 多方块与推进光效）----
    public static final ModConfigSpec.DoubleValue THRUSTER_LIGHT_DISTANCE;
    public static final ModConfigSpec.DoubleValue THRUSTER_LIGHT_RANGE;

    public static final ModConfigSpec SPEC;

    static {
        BUILDER.comment("kinematics and thresholds (numeric prototype v1)").push("kinematics");
        M_SURVIVE = BUILDER.comment("M_survive: move required at flash day (100) to survive")
                .defineInRange("m_survive", 22800.0, 1.0, 1.0e12);
        M_TARGET = BUILDER.comment("M_target: move required to arrive at the new star system (must be > m_survive)")
                .defineInRange("m_target", 245000.0, 1.0, 1.0e12);
        A = BUILDER.comment("traction coefficient a in vspeed positive term")
                .defineInRange("a", 1.0, 0.0, 100.0);
        B = BUILDER.comment("passive decay coefficient b: fraction of (speed - target) bled per day")
                .defineInRange("b", 0.12, 0.0001, 10.0);
        BUILDER.pop();

        BUILDER.comment("four engine tiers: stable = contribution to speed_stable, drive = contribution to vspeed")
                .push("engines");
        double[] st = {6.0, 18.0, 50.0, 140.0};
        double[] dr = {0.6, 2.4, 8.0, 28.0};
        for (int i = 0; i < 4; i++) {
            final int tier = i + 1;
            TIER_STABLE[i] = BUILDER.defineInRange("tier" + tier + "_stable", st[i], 0.0, 1.0e9);
            TIER_DRIVE[i] = BUILDER.defineInRange("tier" + tier + "_drive", dr[i], 0.0, 1.0e9);
        }
        BUILDER.pop();

        BUILDER.comment("timeline in game days").push("timeline");
        FLASH_DAY = BUILDER.defineInRange("flash_day", 100, 2, 1000000);
        DEADLINE_DAY = BUILDER.defineInRange("deadline_day", 5000, 2, 1000000);
        OVERLOAD_LAST_DAY = BUILDER.defineInRange("overload_last_day", 95, 1, 1000000);
        EXPLOSION_FIRST_DAY = BUILDER.defineInRange("explosion_first_day", 100, 2, 1000000);
        EXPLOSION_MAX_DELAY = BUILDER.comment("overloaded engines explode on a random day in [explosion_first_day, + this delay]")
                .defineInRange("explosion_max_delay", 3, 0, 30);
        BUILDER.pop();

        BUILDER.comment("helium flash show timeline in ticks (design 2.2; the server drives the stage machine, clients render the stage packets)")
                .push("flash");
        FLASH_GROW_TICKS = BUILDER.comment("GROWING: the sun grows larger and larger before the peak (default 240 = 12s)")
                .defineInRange("grow_ticks", 240, 1, 72000);
        FLASH_PEAK_TICKS = BUILDER.comment("PEAK: peak flash moment before the branch")
                .defineInRange("peak_ticks", 20, 1, 72000);
        FLASH_SHRINK_TICKS = BUILDER.comment("SHRINK (survived branch, move >= m_survive): the sun collapses and ejects corona matter")
                .defineInRange("shrink_ticks", 60, 1, 72000);
        FLASH_WHITE_TICKS = BUILDER.comment("WHITE_OUT (failed branch, move < m_survive): full-screen whiteout and fade before FAILED")
                .defineInRange("whiteout_ticks", 120, 1, 72000);
        BUILDER.pop();

        BUILDER.comment("piecewise temperature in Celsius; continuity verified by numeric prototype").push("temperature");
        T_BASE = BUILDER.defineInRange("t_base", 15.0, -200.0, 1000.0);
        STAGE_D1 = BUILDER.comment("stage 1 delta T; stage i delta T = d1*(1+alpha*(i-1)), 10 stages of 10 days")
                .defineInRange("stage_d1", 6.0, 0.0, 1000.0);
        STAGE_ALPHA = BUILDER.defineInRange("stage_alpha", 0.15, 0.0, 10.0);
        K1 = BUILDER.comment("cooling per unit move during the first 100 days")
                .defineInRange("k1", 0.00410088, 0.0, 10.0);
        K2 = BUILDER.comment("cooling per unit move while drifting away from the sun")
                .defineInRange("k2", 0.000484634, 0.0, 10.0);
        K3 = BUILDER.comment("warming per unit move while approaching the new star system")
                .defineInRange("k3", 0.00141509, 0.0, 10.0);
        T_FLASH_BASE = BUILDER.defineInRange("t_flash_base", 33.0, -200.0, 5000.0);
        T_NORMAL = BUILDER.defineInRange("t_normal", 15.0, -200.0, 1000.0);
        R_APPROACH = BUILDER.comment("approach corridor distance R_approach (covers ~100 days of braking window)")
                .defineInRange("r_approach", 53000.0, 1.0, 1.0e12);
        T_COLD_FLOOR = BUILDER.comment("coldest environment temperature (Celsius) reached after the flash; remains until approaching the new star")
                .defineInRange("cold_floor_c", -100.0, -273.0, 0.0);
        T_COLD_DESCENT_DAYS = BUILDER.comment("game days after the flash during which the environment temperature descends to cold_floor_c")
                .defineInRange("cold_descent_days", 10, 1, 100);
        BUILDER.pop();

        BUILDER.comment("control session lease for CC-driven engines (design 3.4.1)")
                .push("control");
        ENGINE_LEASE_TICKS = BUILDER.comment("ticks a heartbeat stays valid while engine and computer chunks are loaded; beyond this the engine goes FAULT")
                .defineInRange("heartbeat_lease_ticks", 100, 1, 72000);
        ENGINE_GRACE_TICKS = BUILDER.comment("ticks after the chunks reload during which a FROZEN engine waits for a heartbeat before going FAULT")
                .defineInRange("reload_grace_ticks", 100, 0, 72000);
        BUILDER.pop();

        BUILDER.comment("climate layer: mitc planetary temperature + realistic mechanisms, fed into ColdSweat world temperature (all values in Celsius unless noted)")
                .push("climate");
        CLIMATE_ENABLED = BUILDER.comment("master switch: when true mitc owns the overworld world temperature in ColdSweat")
                .define("enabled", true);
        CLIMATE_ASTRO_ENABLED = BUILDER.comment("include the planetary phase temperature from design 2.6 (T(day, move)) as the base air temperature")
                .define("use_planetary_temperature", true);
        CLIMATE_APPARENT_ENABLED = BUILDER.comment("include the apparent temperature term (wind chill / mugginess, uses AW humidity and wind speed)")
                .define("apparent_temperature", true);
        CLIMATE_DIURNAL_C = BUILDER.comment("day/night temperature amplitude in Celsius at noon/midnight with clear sky")
                .defineInRange("diurnal_amplitude_c", 5.0, 0.0, 30.0);
        CLIMATE_LAPSE_C_PER_BLOCK = BUILDER.comment("temperature drop per block of altitude above sea level (real atmosphere ~0.0065 C/block)")
                .defineInRange("lapse_c_per_block", 0.0065, 0.0, 0.5);
        CLIMATE_SEA_LEVEL = BUILDER.comment("reference altitude (Y) of the lapse rate")
                .defineInRange("sea_level", 64, -2048, 2048);
        CLIMATE_SHELTER_FACTOR = BUILDER.comment("how much of diurnal / wind still applies when the space is enclosed (0 = fully sheltered, 1 = no shelter)")
                .defineInRange("shelter_factor", 0.2, 0.0, 1.0);
        CLIMATE_WEATHER_SHELTER_FACTOR = BUILDER.comment("how much of the weather temperature anomaly still applies when the space is enclosed")
                .defineInRange("weather_shelter_factor", 0.35, 0.0, 1.0);
        CLIMATE_ENCLOSURE_RADIUS = BUILDER.comment("max radius (blocks) of the air flood-fill used to decide whether a space is enclosed / open to sky")
                .defineInRange("enclosure_scan_radius", 20.0, 1.0, 128.0);
        CLIMATE_ENCLOSURE_MAX_VISITED = BUILDER.comment("max air cells visited by the enclosure flood-fill before giving up (treated as enclosed)")
                .defineInRange("enclosure_max_visited", 2048, 64, 131072);
        CLIMATE_ENCLOSURE_CACHE_TICKS = BUILDER.comment("ticks to cache an enclosure result per (dimension, position); 0 disables caching")
                .defineInRange("enclosure_cache_ticks", 40, 0, 12000);
        CLIMATE_BIOME_REF_C = BUILDER.comment("biome baseline temperature treated as neutral (C) and removed from the biome anomaly")
                .defineInRange("biome_reference_c", 15.0, -100.0, 100.0);
        CLIMATE_MIN_C = BUILDER.comment("clamp for the final felt world temperature (Celsius)")
                .defineInRange("min_world_c", -120.0, -300.0, 0.0);
        CLIMATE_MAX_C = BUILDER.comment("clamp for the final felt world temperature (Celsius)")
                .defineInRange("max_world_c", 120.0, 0.0, 300.0);
        CLIMATE_ENGINE_HEAT_ENABLED = BUILDER.comment("running planetary engines radiate waste heat to nearby players")
                .define("engine_heat", true);
        CLIMATE_ENGINE_HEAT_RADIUS = BUILDER.comment("radius in blocks around an online engine controller that receives waste heat")
                .defineInRange("engine_heat_radius", 32.0, 1.0, 256.0);
        CLIMATE_ENGINE_HEAT_T1_C = BUILDER.comment("waste heat at the controller of an online T1 engine (C, falls off with distance squared)")
                .defineInRange("engine_heat_t1_c", 25.0, 0.0, 300.0);
        BUILDER.pop();

        BUILDER.comment("engine thruster (mitc:engine_thruster; auto-assembled 1/3/5/7 multiblock) exhaust light effect")
                .push("thruster");
        THRUSTER_LIGHT_DISTANCE = BUILDER.comment("max distance (blocks) from an online engine controller (ACTIVE/FROZEN with thrust target > 0) within which a thruster cluster lights up")
                .defineInRange("light_link_distance", 64.0, 1.0, 512.0);
        THRUSTER_LIGHT_RANGE = BUILDER.comment("radius (blocks) around a lit thruster within which the server sends thruster light packets to players")
                .defineInRange("light_client_range", 128.0, 16.0, 512.0);
        BUILDER.pop();

        SPEC = BUILDER.build();
    }

    private MitcConfig() {
    }
}
