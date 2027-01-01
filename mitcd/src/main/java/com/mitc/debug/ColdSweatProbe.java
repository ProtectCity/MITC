package com.mitc.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.lang.reflect.Method;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.ModList;

/**
 * ColdSweat 反射探针：读取玩家的体温特征值（MC 单位，×25 = ℃）与各 Trait 的修正器列表。
 *
 * <p>全部通过反射访问 {@code com.momosoftworks.coldsweat.api.util.Temperature}，未安装 cold_sweat
 * 时不加载任何 ColdSweat 类、不崩溃。</p>
 */
public final class ColdSweatProbe {
    private ColdSweatProbe() {
    }

    public static JsonObject describe(ServerPlayer player) {
        JsonObject o = new JsonObject();
        boolean loaded = ModList.get().isLoaded("cold_sweat");
        o.addProperty("loaded", loaded);
        if (!loaded) {
            return o;
        }
        o.addProperty("mc_unit_to_c", 25.0);
        try {
            Class<?> tempCls = Class.forName("com.momosoftworks.coldsweat.api.util.Temperature");

            Method getTemps = tempCls.getMethod("getTemperatures", LivingEntity.class);
            Object tempsObj = getTemps.invoke(null, player);
            JsonObject temps = new JsonObject();
            JsonObject tempsC = new JsonObject();
            if (tempsObj instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> e : map.entrySet()) {
                    String key = traitName(e.getKey());
                    if (e.getValue() instanceof Number n) {
                        temps.addProperty(key, n.doubleValue());
                        tempsC.addProperty(key, n.doubleValue() * 25.0);
                    } else {
                        temps.addProperty(key, String.valueOf(e.getValue()));
                    }
                }
            }
            o.add("temperatures_mc", temps);
            o.add("temperatures_c", tempsC);

            Method getMods = tempCls.getMethod("getModifiers", LivingEntity.class);
            Object modsObj = getMods.invoke(null, player);
            JsonObject mods = new JsonObject();
            if (modsObj instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> e : map.entrySet()) {
                    String key = traitName(e.getKey());
                    JsonArray arr = new JsonArray();
                    if (e.getValue() instanceof Iterable<?> it) {
                        for (Object modifier : it) {
                            arr.add(describeModifier(modifier));
                        }
                    }
                    mods.add(key, arr);
                }
            }
            o.add("modifiers", mods);
            o.addProperty("world_temp_mc", invokeDouble(tempCls, "get", player, traitWorld(tempCls)));
        } catch (Throwable t) {
            o.addProperty("error", t.toString());
        }
        return o;
    }

    private static Object traitWorld(Class<?> tempCls) throws Exception {
        Class<?> traitCls = Class.forName("com.momosoftworks.coldsweat.api.util.Temperature$Trait");
        Object[] values = traitCls.getEnumConstants();
        if (values != null) {
            for (Object v : values) {
                if (v instanceof Enum<?> en && en.name().equals("WORLD")) {
                    return v;
                }
            }
        }
        return null;
    }

    private static Double invokeDouble(Class<?> tempCls, String method, ServerPlayer player, Object trait) {
        try {
            if (trait == null) {
                return null;
            }
            Method m = tempCls.getMethod("get", LivingEntity.class, trait.getClass());
            Object r = m.invoke(null, player, trait);
            return r instanceof Number n ? n.doubleValue() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String traitName(Object key) {
        if (key instanceof Enum<?> en) {
            return en.name();
        }
        return String.valueOf(key);
    }

    private static JsonElement describeModifier(Object modifier) {
        JsonObject o = new JsonObject();
        if (modifier == null) {
            return o;
        }
        o.addProperty("class", modifier.getClass().getName());
        try {
            Object id = modifier.getClass().getMethod("getID").invoke(modifier);
            o.addProperty("id", String.valueOf(id));
        } catch (Throwable ignored) {
            // 没有 getID 的实现就只保留类名
        }
        try {
            Object v = modifier.getClass().getMethod("getTicksExisted").invoke(modifier);
            if (v instanceof Number n) {
                o.addProperty("ticks_existed", n.intValue());
            }
        } catch (Throwable ignored) {
        }
        try {
            Object v = modifier.getClass().getMethod("getTickRate").invoke(modifier);
            if (v instanceof Number n) {
                o.addProperty("tick_rate", n.intValue());
            }
        } catch (Throwable ignored) {
        }
        try {
            Object v = modifier.getClass().getMethod("getExpireTime").invoke(modifier);
            if (v instanceof Number n) {
                o.addProperty("expire_time", n.intValue());
            }
        } catch (Throwable ignored) {
        }
        return o;
    }
}
