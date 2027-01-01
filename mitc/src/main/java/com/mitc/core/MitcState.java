package com.mitc.core;

import com.mitc.engine.EngineInstance;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 世界级隐藏状态（存档 {@code data/mitc_world_state.dat}）：游戏日、隐藏变量 speed/vspeed/move、
 * 发动机台账、过载标记与爆炸日、阶段与结算结果。
 *
 * <p>只存数据与访问器，规则全部在 {@link MitcSim}。</p>
 */
public class MitcState extends SavedData {
    public static final int TIERS = 4;
    public static final String DATA_NAME = "mitc_world_state";

    public static final SavedData.Factory<MitcState> FACTORY = new SavedData.Factory<>(MitcState::new, MitcState::load);

    private int day;
    private boolean initialized;
    private double move;
    private double speed;
    private double vspeed;
    private double stable;
    private double drive;
    private double supply = 1.0;
    private Phase phase = Phase.ESCAPE;
    private boolean survivedFlash;
    private boolean overloadUsed;
    /** 氦闪演出状态机（B3）：阶段、起点 gameTime、是否已判定结果。 */
    private FlashEvent flashEvent = FlashEvent.IDLE;
    private long flashStartGameTime;
    private boolean flashDecided;
    /** 调试台账（/mitc engine add 等命令操作；正式来源是 {@link #instances}）。 */
    private final int[] engines = new int[TIERS];
    private final int[] overloaded = new int[TIERS];
    private final int[] explosionDay = new int[TIERS];
    /** 真实多方块发动机实例（D1/T1 起）。 */
    private final List<EngineInstance> instances = new ArrayList<>();
    private int nextEngineId = 1;
    private int arrivalDay = -1;
    /** 抵达后是否已把视觉时间切回白天（一次性）。 */
    private boolean arrivalClockApplied;
    private int explodedEngines;
    private String failReason = "";

    public MitcState() {
        setDirty(false);
    }

    // ------------------------------------------------------------------ persistence

    public static MitcState load(CompoundTag tag, HolderLookup.Provider registries) {
        MitcState s = new MitcState();
        s.day = tag.getInt("day");
        s.initialized = tag.getBoolean("initialized");
        s.move = tag.getDouble("move");
        s.speed = tag.getDouble("speed");
        s.vspeed = tag.getDouble("vspeed");
        s.stable = tag.getDouble("stable");
        s.drive = tag.getDouble("drive");
        s.supply = tag.contains("supply") ? tag.getDouble("supply") : 1.0;
        s.phase = Phase.byId(tag.getInt("phase"));
        s.survivedFlash = tag.getBoolean("survived_flash");
        s.overloadUsed = tag.getBoolean("overload_used");
        s.flashEvent = FlashEvent.byId(tag.getInt("flash_event"));
        s.flashStartGameTime = tag.getLong("flash_start_game_time");
        s.flashDecided = tag.getBoolean("flash_decided");
        int[] e = tag.getIntArray("engines");
        int[] o = tag.getIntArray("overloaded");
        int[] x = tag.getIntArray("explosion_day");
        for (int i = 0; i < TIERS; i++) {
            s.engines[i] = i < e.length ? e[i] : 0;
            s.overloaded[i] = i < o.length ? o[i] : 0;
            s.explosionDay[i] = i < x.length ? x[i] : 0;
        }
        s.arrivalDay = tag.contains("arrival_day") ? tag.getInt("arrival_day") : -1;
        s.arrivalClockApplied = tag.getBoolean("arrival_clock_applied");
        s.explodedEngines = tag.getInt("exploded_engines");
        s.failReason = tag.getString("fail_reason");
        ListTag instList = tag.getList("instances", Tag.TAG_COMPOUND);
        for (int i = 0; i < instList.size(); i++) {
            s.instances.add(EngineInstance.load(instList.getCompound(i)));
        }
        s.nextEngineId = Math.max(1, tag.getInt("next_engine_id"));
        s.setDirty(false);
        return s;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("day", day);
        tag.putBoolean("initialized", initialized);
        tag.putDouble("move", move);
        tag.putDouble("speed", speed);
        tag.putDouble("vspeed", vspeed);
        tag.putDouble("stable", stable);
        tag.putDouble("drive", drive);
        tag.putDouble("supply", supply);
        tag.putInt("phase", phase.id);
        tag.putBoolean("survived_flash", survivedFlash);
        tag.putBoolean("overload_used", overloadUsed);
        tag.putInt("flash_event", flashEvent.id);
        tag.putLong("flash_start_game_time", flashStartGameTime);
        tag.putBoolean("flash_decided", flashDecided);
        tag.putIntArray("engines", engines.clone());
        tag.putIntArray("overloaded", overloaded.clone());
        tag.putIntArray("explosion_day", explosionDay.clone());
        tag.putInt("arrival_day", arrivalDay);
        tag.putBoolean("arrival_clock_applied", arrivalClockApplied);
        tag.putInt("exploded_engines", explodedEngines);
        tag.putString("fail_reason", failReason == null ? "" : failReason);
        ListTag instList = new ListTag();
        for (EngineInstance inst : instances) {
            instList.add(inst.save());
        }
        tag.put("instances", instList);
        tag.putInt("next_engine_id", nextEngineId);
        return tag;
    }

    // ------------------------------------------------------------------ getters / setters

    public int getDay() {
        return day;
    }

    public void setDay(int day) {
        this.day = day;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void setInitialized(boolean initialized) {
        this.initialized = initialized;
    }

    public double getMove() {
        return move;
    }

    public void setMove(double move) {
        this.move = move;
    }

    public double getSpeed() {
        return speed;
    }

    public void setSpeed(double speed) {
        this.speed = speed;
    }

    public double getVspeed() {
        return vspeed;
    }

    public void setVspeed(double vspeed) {
        this.vspeed = vspeed;
    }

    public double getStable() {
        return stable;
    }

    public void setStable(double stable) {
        this.stable = stable;
    }

    public double getDrive() {
        return drive;
    }

    public void setDrive(double drive) {
        this.drive = drive;
    }

    public double getSupply() {
        return supply;
    }

    public void setSupply(double supply) {
        this.supply = supply;
    }

    public Phase getPhase() {
        return phase;
    }

    public void setPhase(Phase phase) {
        this.phase = phase;
    }

    public boolean isSurvivedFlash() {
        return survivedFlash;
    }

    public void setSurvivedFlash(boolean survivedFlash) {
        this.survivedFlash = survivedFlash;
    }

    public boolean isOverloadUsed() {
        return overloadUsed;
    }

    public void setOverloadUsed(boolean overloadUsed) {
        this.overloadUsed = overloadUsed;
    }

    public FlashEvent getFlashEvent() {
        return flashEvent;
    }

    public void setFlashEvent(FlashEvent flashEvent) {
        this.flashEvent = flashEvent == null ? FlashEvent.IDLE : flashEvent;
    }

    public long getFlashStartGameTime() {
        return flashStartGameTime;
    }

    public void setFlashStartGameTime(long flashStartGameTime) {
        this.flashStartGameTime = flashStartGameTime;
    }

    public boolean isFlashDecided() {
        return flashDecided;
    }

    public void setFlashDecided(boolean flashDecided) {
        this.flashDecided = flashDecided;
    }

    public int getEngine(int tierIndex) {
        return engines[tierIndex];
    }

    public void setEngine(int tierIndex, int count) {
        engines[tierIndex] = Math.max(0, count);
    }

    public int getOverloaded(int tierIndex) {
        return overloaded[tierIndex];
    }

    public void setOverloaded(int tierIndex, int count) {
        overloaded[tierIndex] = Math.max(0, count);
    }

    public int getExplosionDay(int tierIndex) {
        return explosionDay[tierIndex];
    }

    public void setExplosionDay(int tierIndex, int day) {
        explosionDay[tierIndex] = Math.max(0, day);
    }

    public int getArrivalDay() {
        return arrivalDay;
    }

    public boolean isArrivalClockApplied() {
        return arrivalClockApplied;
    }

    public void setArrivalClockApplied(boolean arrivalClockApplied) {
        this.arrivalClockApplied = arrivalClockApplied;
    }

    public void setArrivalDay(int arrivalDay) {
        this.arrivalDay = arrivalDay;
    }

    public int getExplodedEngines() {
        return explodedEngines;
    }

    public void addExplodedEngines(int count) {
        this.explodedEngines += Math.max(0, count);
    }

    public String getFailReason() {
        return failReason;
    }

    public void setFailReason(String failReason) {
        this.failReason = failReason == null ? "" : failReason;
    }

    // ------------------------------------------------------------------ engine instances

    public List<EngineInstance> getInstances() {
        return Collections.unmodifiableList(instances);
    }

    public EngineInstance findInstance(ResourceKey<Level> dimension, BlockPos controllerPos) {
        return findInstance(dimension.location(), controllerPos);
    }

    public EngineInstance findInstance(ResourceLocation dimension, BlockPos controllerPos) {
        for (EngineInstance inst : instances) {
            if (inst.dimension.equals(dimension) && inst.pos.equals(controllerPos)) {
                return inst;
            }
        }
        return null;
    }

    public EngineInstance findInstanceById(int id) {
        for (EngineInstance inst : instances) {
            if (inst.id == id) {
                return inst;
            }
        }
        return null;
    }

    public EngineInstance addInstance(int tier, ResourceKey<Level> dimension, BlockPos controllerPos) {
        EngineInstance inst = new EngineInstance(nextEngineId++, tier, dimension.location(), controllerPos);
        instances.add(inst);
        return inst;
    }

    public boolean removeInstance(int id) {
        return instances.removeIf(inst -> inst.id == id);
    }

    public void clearInstances() {
        instances.clear();
    }

    /** 该等级在线且未爆炸的实例数量。 */
    public int countActiveInstances(int tierIndex) {
        int tier = tierIndex + 1;
        int n = 0;
        for (EngineInstance inst : instances) {
            if (inst.tier == tier && inst.isActive()) {
                n++;
            }
        }
        return n;
    }

    /** 该等级带过载标记且尚未爆炸的实例数量。 */
    public int countOverloadedInstances(int tierIndex) {
        int tier = tierIndex + 1;
        int n = 0;
        for (EngineInstance inst : instances) {
            if (inst.tier == tier && inst.overloaded && !inst.exploded) {
                n++;
            }
        }
        return n;
    }

    /** 全部发动机总数：调试台账 + 在线实例。 */
    public int totalEngines() {
        int n = 0;
        for (int c : engines) {
            n += c;
        }
        for (EngineInstance inst : instances) {
            if (inst.isActive()) {
                n++;
            }
        }
        return n;
    }

    /** 全部过载标记数：调试台账 + 未爆炸的过载实例。 */
    public int totalOverloaded() {
        int n = 0;
        for (int c : overloaded) {
            n += c;
        }
        for (EngineInstance inst : instances) {
            if (inst.overloaded && !inst.exploded) {
                n++;
            }
        }
        return n;
    }
}
