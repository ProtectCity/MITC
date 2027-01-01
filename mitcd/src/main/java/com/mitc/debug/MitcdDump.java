package com.mitc.debug;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mitc.climate.ClimateModel;
import com.mitc.climate.ClimateService;
import com.mitc.climate.SkyExposure;
import com.mitc.climate.WeatherProbe;
import com.mitc.climate.WeatherSample;
import com.mitc.config.MitcConfig;
import com.mitc.core.MitcEvents;
import com.mitc.core.MitcSim;
import com.mitc.core.MitcState;
import com.mitc.core.Phase;
import com.mitc.engine.EngineInstance;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * 调试 JSON 构建器：所有对外输出的数据都在这里组装为 {@link JsonObject}（面向机器解析）。
 */
public final class MitcdDump {
    private static final Gson GSON = new GsonBuilder()
            .serializeSpecialFloatingPointValues()
            .disableHtmlEscaping()
            .create();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");
    private static final int MAX_LOG_LINES = 400;
    private static final int MAX_RAW_CONFIG_CHARS = 20000;

    private MitcdDump() {
    }

    public static Gson gson() {
        return GSON;
    }

    // ------------------------------------------------------------------ top level

    public static JsonObject snapshot(MinecraftServer server) {
        JsonObject o = new JsonObject();
        o.addProperty("schema", 1);
        o.addProperty("generated_at", LocalDateTime.now().format(TS));
        o.addProperty("generated_at_epoch_ms", System.currentTimeMillis());
        o.add("meta", meta(server));
        o.add("state", state(server));
        o.add("instances", instances(server));
        o.add("world", world(server));
        o.add("players", players(server));
        o.add("climate", climate(server));
        o.add("config", config(server));
        o.add("history", MitcdEvents.samples());
        o.add("log", mitcLog(200));
        return o;
    }

    private static JsonObject meta(MinecraftServer server) {
        JsonObject o = new JsonObject();
        o.addProperty("mitcd_version", modVersion(Mitcd.MODID));
        o.addProperty("mitc_version", modVersion("mitc"));
        o.addProperty("mitc_compat_version", modVersion("mitc_compat"));
        o.addProperty("mc_version", server.getServerVersion());
        o.addProperty("neo_version", modVersion("neoforge"));
        o.addProperty("game_dir", FMLPaths.GAMEDIR.get().toString());
        o.addProperty("server_dir", server.getServerDirectory().toString());
        o.addProperty("mitcd_dir", MitcdFiles.dir().toString());
        o.addProperty("tick_count", server.getTickCount());
        o.addProperty("player_count", server.getPlayerCount());
        o.addProperty("max_players", server.getPlayerList().getMaxPlayers());
        o.addProperty("dedicated", server.isDedicatedServer());
        o.addProperty("singleplayer", server.isSingleplayer());
        o.addProperty("mod_count", ModList.get().getMods().size());
        JsonObject flags = new JsonObject();
        for (String id : new String[]{"mitc", "mitc_compat", "cold_sweat", "advancedweather", "computercraft",
                "kubejs", "security_connect", "timeless_and_classic_guns", "voicechat"}) {
            flags.addProperty(id, ModList.get().isLoaded(id));
        }
        o.add("loaded", flags);
        o.add("mods", mods(server));
        return o;
    }

    private static String modVersion(String modId) {
        try {
            var container = ModList.get().getModContainerById(modId);
            return container.map(c -> c.getModInfo().getVersion().toString()).orElse(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static JsonObject mods(MinecraftServer server) {
        JsonObject o = new JsonObject();
        try {
            ModList.get().getMods().forEach(info -> o.addProperty(info.getModId(), info.getVersion().toString()));
        } catch (Throwable t) {
            o.addProperty("error", t.toString());
        }
        return o;
    }

    // ------------------------------------------------------------------ state

    public static int mitcDay(MinecraftServer server) {
        try {
            return MitcEvents.getState(server).getDay();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static JsonObject state(MinecraftServer server) {
        MitcState s = MitcEvents.getState(server);
        ServerLevel ow = server.overworld();
        long gameTime = ow == null ? 0 : ow.getGameTime();
        int worldDay = (int) (gameTime / 24000L);

        JsonObject o = new JsonObject();
        o.addProperty("day", s.getDay());
        o.addProperty("world_day_by_gametime", worldDay);
        o.addProperty("initialized", s.isInitialized());
        o.addProperty("phase", s.getPhase().name());
        o.addProperty("phase_id", s.getPhase().id);
        o.addProperty("move", s.getMove());
        o.addProperty("speed", s.getSpeed());
        o.addProperty("vspeed", s.getVspeed());
        o.addProperty("stable", s.getStable());
        o.addProperty("drive", s.getDrive());
        o.addProperty("supply", s.getSupply());
        o.addProperty("survived_flash", s.isSurvivedFlash());
        o.addProperty("flash_event", s.getFlashEvent().name());
        o.addProperty("flash_event_id", s.getFlashEvent().id);
        o.addProperty("flash_decided", s.isFlashDecided());
        o.addProperty("flash_start_game_time", s.getFlashStartGameTime());
        o.addProperty("flash_elapsed_ticks",
                s.getFlashEvent().isPlaying() ? Math.max(0L, gameTime - s.getFlashStartGameTime()) : 0L);
        o.addProperty("overload_used", s.isOverloadUsed());
        o.addProperty("arrival_day", s.getArrivalDay());
        o.addProperty("arrival_clock_applied", s.isArrivalClockApplied());
        o.addProperty("exploded_engines", s.getExplodedEngines());
        o.addProperty("fail_reason", s.getFailReason());
        o.addProperty("next_engine_id", reflectInt(s, "nextEngineId"));

        JsonArray ledgers = new JsonArray();
        for (int i = 0; i < MitcState.TIERS; i++) {
            JsonObject t = new JsonObject();
            t.addProperty("tier", i + 1);
            t.addProperty("ledger_engines", s.getEngine(i));
            t.addProperty("ledger_overloaded", s.getOverloaded(i));
            t.addProperty("ledger_explosion_day", s.getExplosionDay(i));
            ledgers.add(t);
        }
        o.add("ledgers", ledgers);

        // 派生量（与结算同源）
        double stableNow = MitcSim.engineStable(s);
        double driveNow = MitcSim.engineDrive(s);
        double vspeedNow = MitcSim.computeVspeed(s.getSpeed(), stableNow, driveNow, s.getSupply());
        int flashDay = MitcConfig.FLASH_DAY.get();
        JsonObject derived = new JsonObject();
        derived.addProperty("stable_now", stableNow);
        derived.addProperty("drive_now", driveNow);
        derived.addProperty("target_speed", s.getSupply() * stableNow);
        derived.addProperty("vspeed_now", vspeedNow);
        derived.addProperty("temperature_c", MitcSim.temperature(s));
        derived.addProperty("stage_heat", MitcSim.stageHeat(s.getDay()));
        derived.addProperty("flash_day", flashDay);
        derived.addProperty("days_to_flash", flashDay - s.getDay());
        derived.addProperty("predicted_move_at_flash_minus_1",
                s.getMove() + Math.max(0, (flashDay - 1) - s.getDay()) * s.getSpeed());
        derived.addProperty("overload_check", MitcSim.checkOverload(s).name());
        derived.addProperty("total_engines", s.totalEngines());
        derived.addProperty("total_overloaded", s.totalOverloaded());
        JsonObject phaseTemp = new JsonObject();
        for (int d : new int[]{s.getDay(), s.getDay() + 1, flashDay - 1, flashDay, flashDay + 1,
                flashDay + MitcConfig.T_COLD_DESCENT_DAYS.get()}) {
            phaseTemp.addProperty("day_" + d, temperatureAt(s, d));
        }
        derived.add("temperature_by_day", phaseTemp);
        o.add("derived", derived);

        try {
            CompoundTag nbt = s.save(new CompoundTag(), server.registryAccess());
            o.addProperty("nbt", nbt.toString());
        } catch (Throwable t) {
            o.addProperty("nbt_error", t.toString());
        }
        return o;
    }

    /** 不修改状态的前瞻温度：按给定 day 估算（沿用当前 phase 与 move）。 */
    private static double temperatureAt(MitcState s, int day) {
        if (day <= 0) {
            return Double.NaN;
        }
        int currentDay = s.getDay();
        java.lang.reflect.Field f;
        try {
            f = MitcState.class.getDeclaredField("day");
            f.setAccessible(true);
        } catch (Throwable t) {
            return Double.NaN;
        }
        try {
            f.setInt(s, day);
            return MitcSim.temperature(s);
        } catch (Throwable t) {
            return Double.NaN;
        } finally {
            try {
                f.setInt(s, currentDay);
            } catch (Throwable ignored) {
            }
        }
    }

    private static int reflectInt(Object obj, String field) {
        try {
            java.lang.reflect.Field f = obj.getClass().getDeclaredField(field);
            f.setAccessible(true);
            return f.getInt(obj);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ instances

    private static JsonObject instances(MinecraftServer server) {
        MitcState s = MitcEvents.getState(server);
        ServerLevel ow = server.overworld();
        long now = ow == null ? 0 : ow.getGameTime();
        long lease = MitcConfig.ENGINE_LEASE_TICKS.get();
        long grace = MitcConfig.ENGINE_GRACE_TICKS.get();

        JsonObject o = new JsonObject();
        o.addProperty("count", s.getInstances().size());
        o.addProperty("game_time", now);
        o.addProperty("lease_ticks", lease);
        o.addProperty("grace_ticks", grace);
        JsonArray arr = new JsonArray();
        int active = 0;
        int frozen = 0;
        int none = 0;
        int fault = 0;
        int exploded = 0;
        for (EngineInstance inst : s.getInstances()) {
            JsonObject e = new JsonObject();
            e.addProperty("id", inst.id);
            e.addProperty("tier", inst.tier);
            e.addProperty("dimension", inst.dimension.toString());
            e.add("pos", pos(inst.pos));
            e.addProperty("online", inst.online);
            e.addProperty("overloaded", inst.overloaded);
            e.addProperty("explosion_day", inst.explosionDay);
            e.addProperty("exploded", inst.exploded);
            e.addProperty("control_state", inst.controlState.name());
            e.addProperty("fault_code", inst.faultCode == null ? "" : inst.faultCode);
            e.addProperty("control_label", inst.controlLabel());
            e.addProperty("is_active", inst.isActive());
            e.addProperty("last_heartbeat_game_time", inst.lastHeartbeatGameTime);
            e.addProperty("heartbeat_age_ticks", now - inst.lastHeartbeatGameTime);
            e.addProperty("lease_remaining_ticks", lease - (now - inst.lastHeartbeatGameTime));
            e.addProperty("grace_deadline_game_time", inst.graceDeadlineGameTime);
            e.addProperty("grace_remaining_ticks", inst.graceDeadlineGameTime == 0 ? 0 : inst.graceDeadlineGameTime - now);
            e.addProperty("computer_pos_present", inst.computerPos != null);
            if (inst.computerPos != null) {
                e.add("computer_pos", pos(inst.computerPos));
            } else {
                e.add("computer_pos", JsonNull.INSTANCE);
            }
            if (inst.computerDimension != null) {
                e.addProperty("computer_dimension", inst.computerDimension.toString());
            } else {
                e.addProperty("computer_dimension", (String) null);
            }
            e.addProperty("peripheral_linked", inst.peripheralLinked);
            e.addProperty("peripheral_attached", inst.peripheralAttached);
            try {
                ServerLevel lvl = server.getLevel(ResourceKey.create(Registries.DIMENSION, inst.dimension));
                e.addProperty("engine_chunk_loaded", lvl != null && lvl.isLoaded(inst.pos));
                ServerLevel cl = lvl;
                if (inst.computerPos != null && inst.computerDimension != null) {
                    cl = server.getLevel(ResourceKey.create(Registries.DIMENSION, inst.computerDimension));
                }
                e.addProperty("computer_chunk_loaded", inst.computerPos == null || (cl != null && cl.isLoaded(inst.computerPos)));
            } catch (Throwable t) {
                e.addProperty("chunk_check_error", t.toString());
            }
            JsonObject cmd = new JsonObject();
            cmd.addProperty("supply", inst.supplyTarget);
            cmd.addProperty("thrust", inst.thrustTarget);
            cmd.addProperty("cooling", inst.coolingLevel);
            cmd.addProperty("heat_output", inst.heatOutput);
            e.add("commands", cmd);
            e.addProperty("describe", inst.describe());
            arr.add(e);
            if (inst.exploded) {
                exploded++;
            } else {
                switch (inst.controlState) {
                    case ACTIVE -> active++;
                    case FROZEN -> frozen++;
                    case FAULT -> fault++;
                    case NONE -> none++;
                }
            }
        }
        o.add("list", arr);
        JsonObject counts = new JsonObject();
        counts.addProperty("active", active);
        counts.addProperty("frozen", frozen);
        counts.addProperty("none", none);
        counts.addProperty("fault", fault);
        counts.addProperty("exploded", exploded);
        o.add("counts", counts);
        return o;
    }

    // ------------------------------------------------------------------ world

    private static JsonObject world(MinecraftServer server) {
        JsonObject o = new JsonObject();
        o.addProperty("game_time_overworld", server.overworld() == null ? -1 : server.overworld().getGameTime());
        o.addProperty("overworld_height", server.overworld() == null ? -1 : server.overworld().getHeight());
        o.addProperty("overworld_min_y", server.overworld() == null ? 0 : server.overworld().getMinBuildHeight());
        o.addProperty("overworld_max_y", server.overworld() == null ? 0 : server.overworld().getMaxBuildHeight());
        o.addProperty("overworld_day_time", server.overworld() == null ? 0 : server.overworld().getDayTime());
        o.addProperty("overworld_day_time_mod_24000", server.overworld() == null ? 0 : Math.floorMod(server.overworld().getDayTime(), 24000L));
        o.addProperty("overworld_seconds_of_day", server.overworld() == null ? 0 : Math.floorMod(server.overworld().getDayTime(), 24000L) / 20L);
        o.addProperty("difficulty", server.getWorldData().getDifficulty().getKey());
        o.addProperty("hardcore", server.getWorldData().isHardcore());
        JsonArray levels = new JsonArray();
        for (ServerLevel level : server.getAllLevels()) {
            JsonObject l = new JsonObject();
            l.addProperty("dimension", level.dimension().location().toString());
            l.addProperty("game_time", level.getGameTime());
            l.addProperty("day_time", level.getDayTime());
            l.addProperty("day_time_mod_24000", Math.floorMod(level.getDayTime(), 24000L));
            l.addProperty("min_y", level.getMinBuildHeight());
            l.addProperty("height", level.getHeight());
            l.addProperty("max_y", level.getMaxBuildHeight());
            l.addProperty("raining", level.isRaining());
            l.addProperty("thundering", level.isThundering());
            l.addProperty("rain_level", level.getRainLevel(1.0F));
            l.addProperty("thunder_level", level.getThunderLevel(1.0F));
            l.addProperty("player_count", level.players().size());
            try {
                l.addProperty("loaded_chunks", level.getChunkSource().getLoadedChunksCount());
            } catch (Throwable ignored) {
            }
            try {
                l.addProperty("entity_count", level.getAllEntities() == null ? -1 : countEntities(level));
            } catch (Throwable ignored) {
            }
            levels.add(l);
        }
        o.add("levels", levels);
        return o;
    }

    private static int countEntities(ServerLevel level) {
        final int[] n = {0};
        level.getAllEntities().forEach(e -> n[0]++);
        return n[0];
    }

    // ------------------------------------------------------------------ players

    private static JsonObject players(MinecraftServer server) {
        JsonObject o = new JsonObject();
        JsonArray arr = new JsonArray();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            ServerLevel level = p.serverLevel();
            BlockPos bp = p.blockPosition();
            JsonObject pl = new JsonObject();
            pl.addProperty("name", p.getScoreboardName());
            pl.addProperty("uuid", p.getUUID().toString());
            pl.addProperty("dimension", level.dimension().location().toString());
            pl.addProperty("x", p.getX());
            pl.addProperty("y", p.getY());
            pl.addProperty("z", p.getZ());
            pl.add("block_pos", pos(bp));
            pl.addProperty("eye_y", p.getEyeY());
            pl.addProperty("yaw", p.getYRot());
            pl.addProperty("pitch", p.getXRot());
            GameType gt = p.gameMode.getGameModeForPlayer();
            pl.addProperty("game_mode", gt == null ? "UNKNOWN" : gt.getName());
            pl.addProperty("is_creative", p.isCreative());
            pl.addProperty("is_spectator", p.isSpectator());
            pl.addProperty("health", p.getHealth());
            pl.addProperty("max_health", p.getMaxHealth());
            pl.addProperty("absorption", p.getAbsorptionAmount());
            pl.addProperty("food", p.getFoodData().getFoodLevel());
            pl.addProperty("saturation", p.getFoodData().getSaturationLevel());
            pl.addProperty("air_supply", p.getAirSupply());
            pl.addProperty("max_air_supply", p.getMaxAirSupply());
            pl.addProperty("on_ground", p.onGround());
            pl.addProperty("is_sleeping", p.isSleeping());
            pl.addProperty("fall_distance", p.fallDistance);
            pl.addProperty("experience_level", p.experienceLevel);
            pl.addProperty("experience_progress", p.experienceProgress);
            pl.addProperty("total_experience", p.totalExperience);
            pl.addProperty("chunk_loaded", level.isLoaded(bp));

            JsonArray effects = new JsonArray();
            Collection<MobEffectInstance> actives = p.getActiveEffects();
            if (actives != null) {
                for (MobEffectInstance fx : actives) {
                    JsonObject e = new JsonObject();
                    try {
                        e.addProperty("id", String.valueOf(BuiltInRegistries.MOB_EFFECT.getKey(fx.getEffect().value())));
                    } catch (Throwable t) {
                        e.addProperty("id", "?");
                    }
                    e.addProperty("duration", fx.getDuration());
                    e.addProperty("amplifier", fx.getAmplifier());
                    e.addProperty("ambient", fx.isAmbient());
                    effects.add(e);
                }
            }
            pl.add("effects", effects);

            JsonObject eq = new JsonObject();
            eq.add("main_hand", item(p.getMainHandItem()));
            eq.add("off_hand", item(p.getOffhandItem()));
            JsonArray armor = new JsonArray();
            for (ItemStack st : p.getArmorSlots()) {
                armor.add(item(st));
            }
            eq.add("armor", armor);
            JsonArray inv = new JsonArray();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                ItemStack st = p.getInventory().getItem(i);
                if (!st.isEmpty()) {
                    JsonObject it = item(st);
                    it.addProperty("slot", i);
                    inv.add(it);
                }
            }
            eq.add("inventory", inv);
            pl.add("equipment", eq);

            pl.add("coldsweat", ColdSweatProbe.describe(p));

            // mitc 气候层 / 密闭判定 / 天气采样
            JsonObject env = new JsonObject();
            try {
                env.addProperty("sky_exposed", SkyExposure.isExposedToSky(level, bp));
                env.addProperty("sky_enclosed", SkyExposure.isEnclosed(level, bp));
                env.addProperty("can_see_sky_vanilla", level.canSeeSky(bp));
                env.addProperty("player_on_surface", SkyExposure.isPlayerOnSurface(p));
                WeatherSample ws = WeatherProbe.sample(level, bp);
                JsonObject w = new JsonObject();
                w.addProperty("type", ws.type());
                w.addProperty("humidity_pct", ws.humidityPct());
                w.addProperty("wind_kmh", ws.windKmh());
                w.addProperty("local_temp_c", ws.localTempC());
                w.addProperty("source", ws.source());
                env.add("weather_sample", w);
                ClimateService.Breakdown b = ClimateService.evaluate(level, bp);
                env.add("climate_breakdown", b == null ? JsonNull.INSTANCE : breakdown(b));
            } catch (Throwable t) {
                env.addProperty("error", t.toString());
            }
            pl.add("env", env);
            arr.add(pl);
        }
        o.add("list", arr);
        o.addProperty("count", arr.size());
        return o;
    }

    private static JsonObject item(ItemStack st) {
        JsonObject o = new JsonObject();
        if (st == null || st.isEmpty()) {
            o.addProperty("empty", true);
            return o;
        }
        o.addProperty("id", String.valueOf(BuiltInRegistries.ITEM.getKey(st.getItem())));
        o.addProperty("count", st.getCount());
        o.addProperty("damage", st.getDamageValue());
        o.addProperty("max_damage", st.getMaxDamage());
        return o;
    }

    private static JsonObject breakdown(ClimateService.Breakdown b) {
        JsonObject o = new JsonObject();
        o.addProperty("astro_c", b.astroC());
        o.addProperty("biome_delta_c", b.biomeDeltaC());
        o.addProperty("diurnal_c", b.diurnalC());
        o.addProperty("altitude_c", b.altitudeC());
        o.addProperty("weather_c", b.weatherC());
        o.addProperty("air_c", b.airC());
        o.addProperty("apparent_c", b.apparentC());
        o.addProperty("engine_c", b.engineC());
        o.addProperty("felt_c", b.feltC());
        o.addProperty("mc_temp", b.mcTemp());
        o.addProperty("humidity_pct", b.humidityPct());
        o.addProperty("wind_kmh", b.windKmh());
        o.addProperty("cloud", b.cloud());
        o.addProperty("weather_type", b.weatherType());
        o.addProperty("weather_source", b.weatherSource());
        o.addProperty("sky_exposed", b.skyExposed());
        o.addProperty("engine_count", b.engineCount());
        o.addProperty("c_per_mc", ClimateModel.C_PER_MC);
        return o;
    }

    // ------------------------------------------------------------------ climate (server-wide)

    private static JsonObject climate(MinecraftServer server) {
        JsonObject o = new JsonObject();
        ServerLevel ow = server.overworld();
        if (ow == null) {
            return o;
        }
        o.addProperty("advancedweather_loaded", WeatherProbe.advancedWeatherLoaded());
        o.addProperty("cold_sweat_loaded", ModList.get().isLoaded("cold_sweat"));
        o.addProperty("climate_enabled", MitcConfig.CLIMATE_ENABLED.get());
        o.add("overworld_spawn", climateAt(ow, ow.getSharedSpawnPos()));
        JsonArray pl = new JsonArray();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            JsonObject e = new JsonObject();
            e.addProperty("name", p.getScoreboardName());
            e.add("sample", climateAt(p.serverLevel(), p.blockPosition()));
            pl.add(e);
        }
        o.add("players", pl);
        return o;
    }

    private static JsonObject climateAt(ServerLevel level, BlockPos pos) {
        JsonObject e = new JsonObject();
        e.addProperty("dimension", level.dimension().location().toString());
        e.add("pos", pos(pos));
        try {
            e.addProperty("sky_exposed", SkyExposure.isExposedToSky(level, pos));
            e.addProperty("sky_enclosed", SkyExposure.isEnclosed(level, pos));
            WeatherSample ws = WeatherProbe.sample(level, pos);
            JsonObject w = new JsonObject();
            w.addProperty("type", ws.type());
            w.addProperty("humidity_pct", ws.humidityPct());
            w.addProperty("wind_kmh", ws.windKmh());
            w.addProperty("local_temp_c", ws.localTempC());
            w.addProperty("source", ws.source());
            e.add("weather_sample", w);
            ClimateService.Breakdown b = ClimateService.evaluate(level, pos);
            e.add("breakdown", b == null ? JsonNull.INSTANCE : breakdown(b));
        } catch (Throwable t) {
            e.addProperty("error", t.toString());
        }
        return e;
    }

    // ------------------------------------------------------------------ config

    private static JsonObject config(MinecraftServer server) {
        JsonObject o = new JsonObject();
        JsonObject values = new JsonObject();
        for (java.lang.reflect.Field f : MitcConfig.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            String name = f.getName();
            if (name.equals("BUILDER") || name.equals("SPEC")) {
                continue;
            }
            f.setAccessible(true);
            Object v;
            try {
                v = f.get(null);
            } catch (Throwable t) {
                continue;
            }
            if (v instanceof ModConfigSpec.ConfigValue<?> cv) {
                putConfig(values, "", cv);
            } else if (v instanceof Object[] arr) {
                for (int i = 0; i < arr.length; i++) {
                    if (arr[i] instanceof ModConfigSpec.ConfigValue<?> cv) {
                        putConfig(values, name + "[" + i + "]", cv);
                    }
                }
            }
        }
        o.add("mitc_values", values);

        JsonArray raw = new JsonArray();
        Path configDir = FMLPaths.CONFIGDIR.get();
        Path serverConfigDir = FMLPaths.GAMEDIR.get().resolve("serverconfig");
        collectRaw(raw, configDir, serverConfigDir);
        o.add("raw_files", raw);
        return o;
    }

    private static void putConfig(JsonObject out, String prefix, ModConfigSpec.ConfigValue<?> cv) {
        try {
            String path = String.join(".", cv.getPath());
            String key = prefix.isEmpty() ? path : prefix + "." + path;
            Object v;
            try {
                v = cv.get();
            } catch (Throwable t) {
                out.addProperty(key, "<error:" + t + ">");
                return;
            }
            if (v instanceof Boolean b) {
                out.addProperty(key, b);
            } else if (v instanceof Number n) {
                out.addProperty(key, n);
            } else if (v instanceof String s) {
                out.addProperty(key, s);
            } else if (v == null) {
                out.add(key, JsonNull.INSTANCE);
            } else {
                out.addProperty(key, String.valueOf(v));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void collectRaw(JsonArray out, Path configDir, Path serverConfigDir) {
        List<Path> files = new ArrayList<>();
        try {
            if (Files.isDirectory(configDir)) {
                try (Stream<Path> s = Files.list(configDir)) {
                    s.filter(Files::isRegularFile)
                            .filter(p -> {
                                String n = p.getFileName().toString().toLowerCase();
                                return n.startsWith("mitc") || n.equals("fml.toml");
                            })
                            .forEach(files::add);
                }
                for (String sub : new String[]{"coldsweat", "advancedweather", "advanced_weather"}) {
                    Path d = configDir.resolve(sub);
                    if (Files.isDirectory(d)) {
                        try (Stream<Path> s = Files.list(d)) {
                            s.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".toml"))
                                    .forEach(files::add);
                        }
                    }
                }
            }
            if (Files.isDirectory(serverConfigDir)) {
                try (Stream<Path> s = Files.list(serverConfigDir)) {
                    s.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().toLowerCase().startsWith("mitc"))
                            .forEach(files::add);
                }
            }
        } catch (IOException ignored) {
        }
        for (Path p : files) {
            try {
                String content = Files.readString(p, StandardCharsets.UTF_8);
                JsonObject f = new JsonObject();
                f.addProperty("path", p.toString());
                f.addProperty("bytes", Files.size(p));
                boolean trunc = content.length() > MAX_RAW_CONFIG_CHARS;
                f.addProperty("truncated", trunc);
                f.addProperty("content", trunc ? content.substring(0, MAX_RAW_CONFIG_CHARS) : content);
                out.add(f);
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ log

    public static JsonObject mitcLog(int lines) {
        int n = Math.max(1, Math.min(MAX_LOG_LINES, lines));
        JsonObject o = new JsonObject();
        o.add("latest_log_mitc", tailMatching(FMLPaths.GAMEDIR.get().resolve("logs").resolve("latest.log"), n));
        o.add("debug_log_mitc", tailMatching(FMLPaths.GAMEDIR.get().resolve("logs").resolve("debug.log"), n));
        return o;
    }

    private static JsonArray tailMatching(Path file, int n) {
        JsonArray arr = new JsonArray();
        if (!Files.isRegularFile(file)) {
            return arr;
        }
        Deque<String> ring = new ArrayDeque<>();
        try (BufferedReader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                String u = line.toUpperCase();
                if (line.contains("[MITC]") || line.contains("[mitcd]") || u.contains("MITC") || u.contains("MITCD")) {
                    if (ring.size() >= n) {
                        ring.removeFirst();
                    }
                    ring.addLast(line);
                }
            }
        } catch (Throwable ignored) {
        }
        for (String l : ring) {
            arr.add(l);
        }
        return arr;
    }

    // ------------------------------------------------------------------ time series

    /** 每跨一个结算日写入 days.jsonl 的一条记录。 */
    public static JsonObject dayRecord(MinecraftServer server) {
        MitcState s = MitcEvents.getState(server);
        ServerLevel ow = server.overworld();
        JsonObject o = new JsonObject();
        o.addProperty("at", LocalDateTime.now().format(TS));
        o.addProperty("epoch_ms", System.currentTimeMillis());
        o.addProperty("game_time", ow == null ? -1 : ow.getGameTime());
        o.addProperty("world_day", ow == null ? -1 : (int) (ow.getGameTime() / 24000L));
        o.addProperty("day", s.getDay());
        o.addProperty("phase", s.getPhase().name());
        o.addProperty("move", s.getMove());
        o.addProperty("speed", s.getSpeed());
        o.addProperty("vspeed", s.getVspeed());
        o.addProperty("stable_now", MitcSim.engineStable(s));
        o.addProperty("drive_now", MitcSim.engineDrive(s));
        o.addProperty("supply", s.getSupply());
        o.addProperty("temperature_c", MitcSim.temperature(s));
        o.addProperty("arrival_day", s.getArrivalDay());
        o.addProperty("fail_reason", s.getFailReason());
        o.addProperty("instances", s.getInstances().size());
        int act = 0;
        for (EngineInstance i : s.getInstances()) {
            if (i.isActive()) {
                act++;
            }
        }
        o.addProperty("active_instances", act);
        return o;
    }

    /** 固定间隔的历史样本。 */
    public static JsonObject sample(MinecraftServer server) {
        MitcState s = MitcEvents.getState(server);
        ServerLevel ow = server.overworld();
        JsonObject o = new JsonObject();
        o.addProperty("game_time", ow == null ? -1 : ow.getGameTime());
        o.addProperty("day_time_mod_24000", ow == null ? 0 : Math.floorMod(ow.getDayTime(), 24000L));
        o.addProperty("world_day", ow == null ? -1 : (int) (ow.getGameTime() / 24000L));
        o.addProperty("day", s.getDay());
        o.addProperty("phase", s.getPhase().name());
        o.addProperty("move", s.getMove());
        o.addProperty("speed", s.getSpeed());
        o.addProperty("temperature_c", MitcSim.temperature(s));
        int act = 0;
        for (EngineInstance i : s.getInstances()) {
            if (i.isActive()) {
                act++;
            }
        }
        o.addProperty("active_instances", act);
        o.addProperty("player_count", server.getPlayerCount());
        JsonArray ps = new JsonArray();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            JsonObject pl = new JsonObject();
            pl.addProperty("name", p.getScoreboardName());
            pl.addProperty("dimension", p.serverLevel().dimension().location().toString());
            pl.addProperty("x", Math.round(p.getX() * 100.0) / 100.0);
            pl.addProperty("y", Math.round(p.getY() * 100.0) / 100.0);
            pl.addProperty("z", Math.round(p.getZ() * 100.0) / 100.0);
            pl.addProperty("health", p.getHealth());
            pl.addProperty("food", p.getFoodData().getFoodLevel());
            ps.add(pl);
        }
        o.add("players", ps);
        return o;
    }

    // ------------------------------------------------------------------ helpers

    public static JsonObject pos(BlockPos p) {
        JsonObject o = new JsonObject();
        o.addProperty("x", p.getX());
        o.addProperty("y", p.getY());
        o.addProperty("z", p.getZ());
        return o;
    }

    /** 按段名返回对应 JSON（供 /mitcd 子命令与快照共用）。 */
    public static JsonObject section(MinecraftServer server, String name) {
        return switch (name) {
            case "meta" -> meta(server);
            case "state" -> state(server);
            case "instances" -> instances(server);
            case "world" -> world(server);
            case "players" -> players(server);
            case "climate" -> climate(server);
            case "config" -> config(server);
            case "mods" -> mods(server);
            case "history" -> {
                JsonObject o = new JsonObject();
                o.add("samples", MitcdEvents.samples());
                o.addProperty("sample_interval_ticks", MitcdEvents.SAMPLE_INTERVAL_TICKS);
                o.addProperty("capacity", MitcdEvents.SAMPLE_RING_CAPACITY);
                yield o;
            }
            case "log" -> mitcLog(200);
            default -> null;
        };
    }
}
