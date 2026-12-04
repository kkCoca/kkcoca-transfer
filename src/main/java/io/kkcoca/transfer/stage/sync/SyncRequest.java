package io.kkcoca.transfer.stage.sync;

import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 数据转储同步请求，描述本次 Sync 调用的批次和过滤范围。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncRequest {

    /** 批次控制记录主键。 */
    private Long batchId;
    /** 任务控制记录主键。 */
    private Long taskId;
    /** 本次同步的数据库过滤列名。 */
    private String filterColumn;
    /** 本次同步的过滤值集合，支持 Long ID 和字符串 processId。 */
    private Set<Object> values = new LinkedHashSet<Object>();

    /**
     * 创建同步请求。
     *
     * @param batchId 批次控制记录主键
     * @param filterColumn 本次同步的数据库过滤列名
     * @param ids 本次同步的过滤值集合
     * @return 同步请求
     */
    public static SyncRequest of(Long batchId, String filterColumn, Set<Long> ids) {
        return ofValues(batchId, null, filterColumn, ids);
    }

    /**
     * 创建同步请求。
     *
     * @param batchId 批次控制记录主键
     * @param taskId 任务控制记录主键
     * @param filterColumn 本次同步的数据库过滤列名
     * @param ids 本次同步的过滤值集合
     * @return 同步请求
     */
    public static SyncRequest of(Long batchId, Long taskId, String filterColumn, Set<Long> ids) {
        return ofValues(batchId, taskId, filterColumn, ids);
    }

    /**
     * 创建通用过滤值同步请求。
     *
     * @param batchId 批次控制记录主键
     * @param filterColumn 本次同步的数据库过滤列名
     * @param values 本次同步的过滤值集合
     * @return 同步请求
     */
    public static SyncRequest ofValues(Long batchId, String filterColumn, Set<?> values) {
        return ofValues(batchId, null, filterColumn, values);
    }

    /**
     * 创建通用过滤值同步请求。
     *
     * @param batchId 批次控制记录主键
     * @param taskId 任务控制记录主键
     * @param filterColumn 本次同步的数据库过滤列名
     * @param values 本次同步的过滤值集合
     * @return 同步请求
     */
    public static SyncRequest ofValues(Long batchId, Long taskId, String filterColumn, Set<?> values) {
        SyncRequest request = new SyncRequest();
        request.setBatchId(batchId);
        request.setTaskId(taskId);
        request.setFilterColumn(filterColumn);
        request.setValues(values);
        return request;
    }

    /**
     * 获取批次控制记录主键。
     *
     * @return 批次控制记录主键
     */
    public Long getBatchId() { return batchId; }

    /**
     * 设置批次控制记录主键。
     *
     * @param batchId 批次控制记录主键
     */
    public void setBatchId(Long batchId) { this.batchId = batchId; }

    /**
     * 获取任务控制记录主键。
     *
     * @return 任务控制记录主键
     */
    public Long getTaskId() { return taskId; }

    /**
     * 设置任务控制记录主键。
     *
     * @param taskId 任务控制记录主键
     */
    public void setTaskId(Long taskId) { this.taskId = taskId; }

    /**
     * 获取本次同步的数据库过滤列名。
     *
     * @return 本次同步的数据库过滤列名
     */
    public String getFilterColumn() { return filterColumn; }

    /**
     * 设置本次同步的数据库过滤列名。
     *
     * @param filterColumn 本次同步的数据库过滤列名
     */
    public void setFilterColumn(String filterColumn) { this.filterColumn = filterColumn; }

    /**
     * 获取 Long 类型过滤值集合。
     *
     * @return Long 类型过滤值集合
     */
    public Set<Long> getIds() {
        return values.stream()
                .filter(Long.class::isInstance)
                .map(Long.class::cast)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * 获取本次同步的过滤值集合。
     *
     * @return 本次同步的过滤值集合
     */
    public Set<Object> getValues() { return Collections.unmodifiableSet(values); }

    /**
     * 设置本次同步的过滤值集合。
     *
     * @param ids 本次同步的过滤值集合
     */
    public void setIds(Set<Long> ids) { setValues(ids); }

    /**
     * 设置本次同步的过滤值集合。
     *
     * @param values 本次同步的过滤值集合
     */
    public void setValues(Set<?> values) {
        this.values = CollectionUtils.isEmpty(values) ? new LinkedHashSet<Object>() : new LinkedHashSet<Object>(values);
    }
}
