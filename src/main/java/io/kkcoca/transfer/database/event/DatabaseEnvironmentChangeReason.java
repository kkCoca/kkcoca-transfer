package io.kkcoca.transfer.database.event;

/** 数据库环境发生变化的原因。 */
public enum DatabaseEnvironmentChangeReason {
    /** 激活新的数据库配置。 */
    ACTIVATED,
    /** 目标库结构升级完成，需要刷新目标库运行期缓存。 */
    TARGET_UPGRADED,
    /** 配置处理失败后恢复原数据库环境。 */
    RESTORED,
    /** 清除数据库配置。 */
    CLEARED
}
