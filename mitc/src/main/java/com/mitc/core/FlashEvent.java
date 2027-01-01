package com.mitc.core;

/**
 * 氦闪演出事件状态机的阶段（设计 2.2 / 计划 B3）。
 *
 * <pre>
 *   IDLE ──（第 flash_day 日正午，判定后）──> GROWING ──> PEAK ──┬─（move ≥ M_survive）──> SHRINK ──> DONE（WANDER）
 *                                                                └─（move &lt; M_survive）──> WHITE_OUT ──> DONE（FAILED）
 * </pre>
 */
public enum FlashEvent {
    IDLE(0, "idle"),
    GROWING(1, "growing"),
    PEAK(2, "peak"),
    SHRINK(3, "shrink"),
    WHITE_OUT(4, "white_out"),
    DONE(5, "done");

    public final int id;
    public final String key;

    FlashEvent(int id, String key) {
        this.id = id;
        this.key = key;
    }

    public static FlashEvent byId(int id) {
        for (FlashEvent e : values()) {
            if (e.id == id) {
                return e;
            }
        }
        return IDLE;
    }

    public boolean isPlaying() {
        return this == GROWING || this == PEAK || this == SHRINK || this == WHITE_OUT;
    }
}
