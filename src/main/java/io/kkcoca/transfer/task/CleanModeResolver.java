package io.kkcoca.transfer.task;

import io.kkcoca.transfer.definition.CleanMode;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.properties.EngineProperties;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 清理模式解析器，统一为批次主流程和 TaskEngine Scheduled Clean 编排提供对象级路由判断。
 *
 * @author by AI.Coding
 * @date 2026-07-11
 */
public class CleanModeResolver {

    /** 按对象类型索引的清理模式。 */
    private final Map<String, CleanMode> modes = new LinkedHashMap<String, CleanMode>();
    /** 按对象类型索引的表级清理并行度。 */
    private final Map<String, Integer> cleanConcurrencies = new LinkedHashMap<String, Integer>();

    /**
     * 根据转储对象定义创建清理模式解析器。
     *
     * @param definitions 转储对象定义列表
     */
    public CleanModeResolver(List<? extends TransferObjectDefinition<?>> definitions) {
        this(definitions, new EngineProperties());
    }

    /**
     * 根据转储对象定义和外部配置创建清理模式解析器。
     *
     * @param definitions 转储对象定义列表
     * @param engineProperties 引擎配置
     */
    public CleanModeResolver(List<? extends TransferObjectDefinition<?>> definitions,
            EngineProperties engineProperties) {
        if (CollectionUtils.isEmpty(definitions)) {
            return;
        }
        EngineProperties effectiveProperties = Objects.isNull(engineProperties)
                ? new EngineProperties() : engineProperties;
        for (TransferObjectDefinition<?> definition : definitions) {
            if (Objects.nonNull(definition) && StringUtils.hasText(definition.getObjectType())) {
                modes.put(definition.getObjectType(), definition.getCleanMode());
                cleanConcurrencies.put(definition.getObjectType(), effectiveProperties.resolveTailCleanConcurrency(
                        definition.getObjectType(), definition.getCleanConcurrency()));
            }
        }
    }

    /**
     * 判断对象是否在批次主流程中清理。
     *
     * @param objectType 对象类型
     * @return 是否使用 Inline 清理
     */
    public boolean isInline(String objectType) {
        return CleanMode.INLINE.equals(resolve(objectType));
    }

    /**
     * 判断对象是否由 TaskEngine 按表调度清理。
     *
     * @param objectType 对象类型
     * @return 是否使用按表调度清理
     */
    public boolean isTableScheduled(String objectType) {
        return CleanMode.TABLE_SCHEDULED.equals(resolve(objectType));
    }

    /** 获取对象所在物理表允许并行执行的 Clean 分组数。 */
    public int resolveCleanConcurrency(String objectType) {
        Integer concurrency = cleanConcurrencies.get(objectType);
        return Objects.isNull(concurrency) || concurrency <= 0 ? 1 : concurrency;
    }

    /** 未知对象保持 Inline 默认策略，避免普通表意外进入独立调度。 */
    private CleanMode resolve(String objectType) {
        CleanMode mode = modes.get(objectType);
        return Objects.isNull(mode) ? CleanMode.INLINE : mode;
    }
}
