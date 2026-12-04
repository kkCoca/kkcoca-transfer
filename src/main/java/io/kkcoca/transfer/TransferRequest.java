package io.kkcoca.transfer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次任务启动请求。
 *
 * <p>框架只识别任务名称和批次大小等通用属性；{@link #parameters()} 中的参数完全由应用定义，
 * 框架不解释其业务含义。</p>
 *
 * @author by AI.Coding
 * @date 2026-08-21
 */
public class TransferRequest {

    /** 转储定义唯一标识。 */
    private String transferKey;
    /** 可选任务名称。 */
    private String taskName;
    /** 可选批次大小。 */
    private Integer batchSize;
    /** 应用自定义业务参数。 */
    private final Map<String, Object> parameters = new LinkedHashMap<String, Object>();

    /** 获取转储定义唯一标识。 */
    public String getTransferKey() { return transferKey; }

    /** 设置转储定义唯一标识。 */
    public void setTransferKey(String transferKey) { this.transferKey = transferKey; }

    /** 获取任务名称。 */
    public String getTaskName() { return taskName; }

    /** 设置任务名称。 */
    public void setTaskName(String taskName) { this.taskName = taskName; }

    /** 获取批次大小。 */
    public Integer getBatchSize() { return batchSize; }

    /** 设置批次大小。 */
    public void setBatchSize(Integer batchSize) { this.batchSize = batchSize; }

    /** 添加或覆盖一个应用自定义参数。 */
    public TransferRequest parameter(String name, Object value) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("业务参数名称不能为空");
        }
        parameters.put(name.trim(), value);
        return this;
    }

    /** 获取一个应用自定义参数。 */
    public Object parameter(String name) {
        return parameters.get(name);
    }

    /** 按类型获取一个应用自定义参数。 */
    public <T> T parameter(String name, Class<T> type) {
        if (type == null) {
            throw new IllegalArgumentException("参数类型不能为空");
        }
        Object value = parameter(name);
        if (value == null) {
            return null;
        }
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("业务参数类型不匹配，name=" + name
                    + ", expected=" + type.getName() + ", actual=" + value.getClass().getName());
        }
        return type.cast(value);
    }

    /** 获取应用参数只读视图。 */
    public Map<String, Object> parameters() {
        return Collections.unmodifiableMap(parameters);
    }
}
