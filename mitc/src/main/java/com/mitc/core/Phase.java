package com.mitc.core;

/** 世界阶段：前 100 日逃逸期 -> 流浪期 -> 抵达 / 失败。 */
public enum Phase {
    ESCAPE(0, "escape"),
    WANDER(1, "wander"),
    ARRIVED(2, "arrived"),
    FAILED(3, "failed");

    public final int id;
    public final String key;

    Phase(int id, String key) {
        this.id = id;
        this.key = key;
    }

    public static Phase byId(int id) {
        for (Phase p : values()) {
            if (p.id == id) {
                return p;
            }
        }
        return ESCAPE;
    }
}
