package io.kkcoca.transfer.control.entity;

import java.sql.Timestamp;

/**
 * 数据转储任务控制记录。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class TaskControl {

    /** 任务控制记录主键。 */
    private Long id;
    /** 任务名称。 */
    private String taskName;
    /** 业务模块。 */
    private String module;
    /** 根对象启动表。 */
    private String rootTable;
    /** 根对象类型。 */
    private String rootObjectType;
    /** 任务筛选条件摘要。 */
    private String filterCondition;
    /** 总批次数。 */
    private Integer totalBatchCount;
    /** 成功批次数。 */
    private Integer successBatchCount;
    /** 失败批次数。 */
    private Integer failedBatchCount;
    /** 任务状态。 */
    private String status;
    /** 失败原因。 */
    private String failReason;
    /** 开始时间。 */
    private Timestamp startTime;
    /** 结束时间。 */
    private Timestamp endTime;
    /** 创建时间。 */
    private Timestamp createTime;
    /** 更新时间。 */
    private Timestamp updateTime;

    /**
     * 获取任务控制记录主键。
     *
     * @return 任务控制记录主键
     */
    public Long getId() {
        return id;
    }

    /**
     * 设置任务控制记录主键。
     *
     * @param id 任务控制记录主键
     */
    public void setId(Long id) {
        this.id = id;
    }

    /**
     * 获取任务名称。
     *
     * @return 任务名称
     */
    public String getTaskName() {
        return taskName;
    }

    /**
     * 设置任务名称。
     *
     * @param taskName 任务名称
     */
    public void setTaskName(String taskName) {
        this.taskName = taskName;
    }

    /**
     * 获取业务模块。
     *
     * @return 业务模块
     */
    public String getModule() {
        return module;
    }

    /**
     * 设置业务模块。
     *
     * @param module 业务模块
     */
    public void setModule(String module) {
        this.module = module;
    }

    /**
     * 获取根对象启动表。
     *
     * @return 根对象启动表
     */
    public String getRootTable() {
        return rootTable;
    }

    /**
     * 设置根对象启动表。
     *
     * @param rootTable 根对象启动表
     */
    public void setRootTable(String rootTable) {
        this.rootTable = rootTable;
    }

    /**
     * 获取根对象类型。
     *
     * @return 根对象类型
     */
    public String getRootObjectType() {
        return rootObjectType;
    }

    /**
     * 设置根对象类型。
     *
     * @param rootObjectType 根对象类型
     */
    public void setRootObjectType(String rootObjectType) {
        this.rootObjectType = rootObjectType;
    }

    /**
     * 获取任务筛选条件摘要。
     *
     * @return 任务筛选条件摘要
     */
    public String getFilterCondition() {
        return filterCondition;
    }

    /**
     * 设置任务筛选条件摘要。
     *
     * @param filterCondition 任务筛选条件摘要
     */
    public void setFilterCondition(String filterCondition) {
        this.filterCondition = filterCondition;
    }

    /**
     * 获取总批次数。
     *
     * @return 总批次数
     */
    public Integer getTotalBatchCount() {
        return totalBatchCount;
    }

    /**
     * 设置总批次数。
     *
     * @param totalBatchCount 总批次数
     */
    public void setTotalBatchCount(Integer totalBatchCount) {
        this.totalBatchCount = totalBatchCount;
    }

    /**
     * 获取成功批次数。
     *
     * @return 成功批次数
     */
    public Integer getSuccessBatchCount() {
        return successBatchCount;
    }

    /**
     * 设置成功批次数。
     *
     * @param successBatchCount 成功批次数
     */
    public void setSuccessBatchCount(Integer successBatchCount) {
        this.successBatchCount = successBatchCount;
    }

    /**
     * 获取失败批次数。
     *
     * @return 失败批次数
     */
    public Integer getFailedBatchCount() {
        return failedBatchCount;
    }

    /**
     * 设置失败批次数。
     *
     * @param failedBatchCount 失败批次数
     */
    public void setFailedBatchCount(Integer failedBatchCount) {
        this.failedBatchCount = failedBatchCount;
    }

    /**
     * 获取任务状态。
     *
     * @return 任务状态
     */
    public String getStatus() {
        return status;
    }

    /**
     * 设置任务状态。
     *
     * @param status 任务状态
     */
    public void setStatus(String status) {
        this.status = status;
    }

    /**
     * 获取失败原因。
     *
     * @return 失败原因
     */
    public String getFailReason() {
        return failReason;
    }

    /**
     * 设置失败原因。
     *
     * @param failReason 失败原因
     */
    public void setFailReason(String failReason) {
        this.failReason = failReason;
    }

    /**
     * 获取开始时间。
     *
     * @return 开始时间
     */
    public Timestamp getStartTime() {
        return startTime;
    }

    /**
     * 设置开始时间。
     *
     * @param startTime 开始时间
     */
    public void setStartTime(Timestamp startTime) {
        this.startTime = startTime;
    }

    /**
     * 获取结束时间。
     *
     * @return 结束时间
     */
    public Timestamp getEndTime() {
        return endTime;
    }

    /**
     * 设置结束时间。
     *
     * @param endTime 结束时间
     */
    public void setEndTime(Timestamp endTime) {
        this.endTime = endTime;
    }

    /**
     * 获取创建时间。
     *
     * @return 创建时间
     */
    public Timestamp getCreateTime() {
        return createTime;
    }

    /**
     * 设置创建时间。
     *
     * @param createTime 创建时间
     */
    public void setCreateTime(Timestamp createTime) {
        this.createTime = createTime;
    }

    /**
     * 获取更新时间。
     *
     * @return 更新时间
     */
    public Timestamp getUpdateTime() {
        return updateTime;
    }

    /**
     * 设置更新时间。
     *
     * @param updateTime 更新时间
     */
    public void setUpdateTime(Timestamp updateTime) {
        this.updateTime = updateTime;
    }
}
