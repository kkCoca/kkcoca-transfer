package io.kkcoca.transfer.control.entity;

import java.sql.Timestamp;

/**
 * 数据转储批次控制记录。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class BatchControl {

    /** 批次控制记录主键。 */
    private Long id;
    /** 所属任务主键。 */
    private Long taskId;
    /** 批次序号。 */
    private Integer batchNo;
    /** 业务模块。 */
    private String module;
    /** 根对象启动表。 */
    private String rootTable;
    /** 根对象类型。 */
    private String rootObjectType;
    /** 根对象 ID 集合。 */
    private String rootIds;
    /** 批次大小。 */
    private Integer batchSize;
    /** 批次状态。 */
    private String status;
    /** 重试次数。 */
    private Integer retryCount;
    /** 批次领取者。 */
    private String workerId;
    /** 批次领取时间。 */
    private Timestamp claimTime;
    /** 失败阶段。 */
    private String failStage;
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
     * 获取批次控制记录主键。
     *
     * @return 批次控制记录主键
     */
    public Long getId() { return id; }

    /**
     * 设置批次控制记录主键。
     *
     * @param id 批次控制记录主键
     */
    public void setId(Long id) { this.id = id; }

    /**
     * 获取所属任务主键。
     *
     * @return 所属任务主键
     */
    public Long getTaskId() { return taskId; }

    /**
     * 设置所属任务主键。
     *
     * @param taskId 所属任务主键
     */
    public void setTaskId(Long taskId) { this.taskId = taskId; }

    /**
     * 获取批次序号。
     *
     * @return 批次序号
     */
    public Integer getBatchNo() { return batchNo; }

    /**
     * 设置批次序号。
     *
     * @param batchNo 批次序号
     */
    public void setBatchNo(Integer batchNo) { this.batchNo = batchNo; }

    /**
     * 获取业务模块。
     *
     * @return 业务模块
     */
    public String getModule() { return module; }

    /**
     * 设置业务模块。
     *
     * @param module 业务模块
     */
    public void setModule(String module) { this.module = module; }

    /**
     * 获取根对象启动表。
     *
     * @return 根对象启动表
     */
    public String getRootTable() { return rootTable; }

    /**
     * 设置根对象启动表。
     *
     * @param rootTable 根对象启动表
     */
    public void setRootTable(String rootTable) { this.rootTable = rootTable; }

    /**
     * 获取根对象类型。
     *
     * @return 根对象类型
     */
    public String getRootObjectType() { return rootObjectType; }

    /**
     * 设置根对象类型。
     *
     * @param rootObjectType 根对象类型
     */
    public void setRootObjectType(String rootObjectType) { this.rootObjectType = rootObjectType; }

    /**
     * 获取根对象 ID 集合。
     *
     * @return 根对象 ID 集合
     */
    public String getRootIds() { return rootIds; }

    /**
     * 设置根对象 ID 集合。
     *
     * @param rootIds 根对象 ID 集合
     */
    public void setRootIds(String rootIds) { this.rootIds = rootIds; }

    /**
     * 获取批次大小。
     *
     * @return 批次大小
     */
    public Integer getBatchSize() { return batchSize; }

    /**
     * 设置批次大小。
     *
     * @param batchSize 批次大小
     */
    public void setBatchSize(Integer batchSize) { this.batchSize = batchSize; }

    /**
     * 获取批次状态。
     *
     * @return 批次状态
     */
    public String getStatus() { return status; }

    /**
     * 设置批次状态。
     *
     * @param status 批次状态
     */
    public void setStatus(String status) { this.status = status; }

    /**
     * 获取重试次数。
     *
     * @return 重试次数
     */
    public Integer getRetryCount() { return retryCount; }

    /**
     * 设置重试次数。
     *
     * @param retryCount 重试次数
     */
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }

    /**
     * 获取批次领取者。
     *
     * @return 批次领取者
     */
    public String getWorkerId() { return workerId; }

    /**
     * 设置批次领取者。
     *
     * @param workerId 批次领取者
     */
    public void setWorkerId(String workerId) { this.workerId = workerId; }

    /**
     * 获取批次领取时间。
     *
     * @return 批次领取时间
     */
    public Timestamp getClaimTime() { return claimTime; }

    /**
     * 设置批次领取时间。
     *
     * @param claimTime 批次领取时间
     */
    public void setClaimTime(Timestamp claimTime) { this.claimTime = claimTime; }

    /**
     * 获取失败阶段。
     *
     * @return 失败阶段
     */
    public String getFailStage() { return failStage; }

    /**
     * 设置失败阶段。
     *
     * @param failStage 失败阶段
     */
    public void setFailStage(String failStage) { this.failStage = failStage; }

    /**
     * 获取失败原因。
     *
     * @return 失败原因
     */
    public String getFailReason() { return failReason; }

    /**
     * 设置失败原因。
     *
     * @param failReason 失败原因
     */
    public void setFailReason(String failReason) { this.failReason = failReason; }

    /**
     * 获取开始时间。
     *
     * @return 开始时间
     */
    public Timestamp getStartTime() { return startTime; }

    /**
     * 设置开始时间。
     *
     * @param startTime 开始时间
     */
    public void setStartTime(Timestamp startTime) { this.startTime = startTime; }

    /**
     * 获取结束时间。
     *
     * @return 结束时间
     */
    public Timestamp getEndTime() { return endTime; }

    /**
     * 设置结束时间。
     *
     * @param endTime 结束时间
     */
    public void setEndTime(Timestamp endTime) { this.endTime = endTime; }

    /**
     * 获取创建时间。
     *
     * @return 创建时间
     */
    public Timestamp getCreateTime() { return createTime; }

    /**
     * 设置创建时间。
     *
     * @param createTime 创建时间
     */
    public void setCreateTime(Timestamp createTime) { this.createTime = createTime; }

    /**
     * 获取更新时间。
     *
     * @return 更新时间
     */
    public Timestamp getUpdateTime() { return updateTime; }

    /**
     * 设置更新时间。
     *
     * @param updateTime 更新时间
     */
    public void setUpdateTime(Timestamp updateTime) { this.updateTime = updateTime; }
}
