package com.mitc.engine;

/**
 * 控制器方块实体与 CC 外设之间的无类型桥（不引用任何 CC 类，保证未安装 CC 时也能安全调用）。
 */
public interface PeripheralBridge {
    /** 控制器方块实体被移除/区块卸载时通知外设，断开其电脑关联。 */
    void onControllerUnloaded();
}
