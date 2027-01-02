package com.mitc.engine;

/**
 * 发动机实例的 CC 控制态（设计 §3.4.1）。
 *
 * <ul>
 *   <li>{@link #NONE} 待握手：成形后尚无程序握手，或服务器重启后尚未重新握手 → 不计在线。</li>
 *   <li>{@link #ACTIVE} 受控：心跳正常（区块已加载）→ 计在线。</li>
 *   <li>{@link #FROZEN} 冻结：发动机或电脑所在区块未加载 → 保持最后控制态继续运行，计在线；
 *       冻结期间持续消耗实例的离线缓冲（缓冲内的消耗品），缓冲耗尽即转 {@link #FAULT}。</li>
 *   <li>{@link #FAULT} 失控：区块已加载时程序退出/崩溃/显式停机/外设断开/心跳超时，或冻结期间离线缓冲耗尽
 *       → 立即退出在线。</li>
 * </ul>
 */
public enum EngineControlState {
    NONE("待握手", false),
    ACTIVE("受控", true),
    FROZEN("冻结", true),
    FAULT("失控", false);

    private final String label;
    private final boolean online;

    EngineControlState(String label, boolean online) {
        this.label = label;
        this.online = online;
    }

    public String label() {
        return label;
    }

    /** 该控制态是否计入在线（参与 speed_stable / drive / 废热等结算）。 */
    public boolean isOnline() {
        return online;
    }
}
