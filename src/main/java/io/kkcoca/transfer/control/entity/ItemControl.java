package io.kkcoca.transfer.control.entity;

import java.sql.Timestamp;

/**
 * 数据转储对象明细控制记录。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class ItemControl {

    /** 对象明细控制记录主键。 */
    private Long id;
    /** 所属任务主键。 */
    private Long taskId;
    /** 所属批次主键。 */
    private Long batchId;
    /** 对象类型。 */
    private String objectType;
    /** 物理表名。 */
    private String tableName;
    /** 对象 ID 集合。 */
    private String objectIds;
    /** 本次同步使用的数据库过滤列。 */
    private String filterColumn;
    /** 本次同步使用的过滤值集合。 */
    private String filterValues;
    /** 读取数量。 */
    private Integer readCount;
    /** 写入数量。 */
    private Integer writeCount;
    /** 同步状态。 */
    private String syncStatus;
    /** 校验状态。 */
    private String verifyStatus;
    /** 校验说明。 */
    private String verifyMessage;
    /** 清理状态。 */
    private String cleanStatus;
    /** 清理数量。 */
    private Integer cleanCount;
    /** 已成功提交处理的 Clean 条件值数量。 */
    private Integer cleanOffset = 0;
    /** 失败原因。 */
    private String failReason;
    /** 重试次数。 */
    private Integer retryCount;
    /** 创建时间。 */
    private Timestamp createTime;
    /** 更新时间。 */
    private Timestamp updateTime;

    /**
     * 获取对象明细控制记录主键。
     *
     * @return 对象明细控制记录主键
     */
    public Long getId() { return id; }

    /**
     * 设置对象明细控制记录主键。
     *
     * @param id 对象明细控制记录主键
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
     * 获取所属批次主键。
     *
     * @return 所属批次主键
     */
    public Long getBatchId() { return batchId; }

    /**
     * 设置所属批次主键。
     *
     * @param batchId 所属批次主键
     */
    public void setBatchId(Long batchId) { this.batchId = batchId; }

    /**
     * 获取对象类型。
     *
     * @return 对象类型
     */
    public String getObjectType() { return objectType; }

    /**
     * 设置对象类型。
     *
     * @param objectType 对象类型
     */
    public void setObjectType(String objectType) { this.objectType = objectType; }

    /**
     * 获取物理表名。
     *
     * @return 物理表名
     */
    public String getTableName() { return tableName; }

    /**
     * 设置物理表名。
     *
     * @param tableName 物理表名
     */
    public void setTableName(String tableName) { this.tableName = tableName; }

    /**
     * 获取对象 ID 集合。
     *
     * @return 对象 ID 集合
     */
    public String getObjectIds() { return objectIds; }

    /**
     * 设置对象 ID 集合。
     *
     * @param objectIds 对象 ID 集合
     */
    public void setObjectIds(String objectIds) { this.objectIds = objectIds; }

    /** 获取本次同步使用的数据库过滤列。 */
    public String getFilterColumn() { return filterColumn; }
    /** 设置本次同步使用的数据库过滤列。 */
    public void setFilterColumn(String filterColumn) { this.filterColumn = filterColumn; }
    /** 获取本次同步使用的过滤值集合。 */
    public String getFilterValues() { return filterValues; }
    /** 设置本次同步使用的过滤值集合。 */
    public void setFilterValues(String filterValues) { this.filterValues = filterValues; }

    /**
     * 获取读取数量。
     *
     * @return 读取数量
     */
    public Integer getReadCount() { return readCount; }

    /**
     * 设置读取数量。
     *
     * @param readCount 读取数量
     */
    public void setReadCount(Integer readCount) { this.readCount = readCount; }

    /**
     * 获取写入数量。
     *
     * @return 写入数量
     */
    public Integer getWriteCount() { return writeCount; }

    /**
     * 设置写入数量。
     *
     * @param writeCount 写入数量
     */
    public void setWriteCount(Integer writeCount) { this.writeCount = writeCount; }

    /**
     * 获取同步状态。
     *
     * @return 同步状态
     */
    public String getSyncStatus() { return syncStatus; }

    /**
     * 设置同步状态。
     *
     * @param syncStatus 同步状态
     */
    public void setSyncStatus(String syncStatus) { this.syncStatus = syncStatus; }

    /**
     * 获取校验状态。
     *
     * @return 校验状态
     */
    public String getVerifyStatus() { return verifyStatus; }

    /**
     * 设置校验状态。
     *
     * @param verifyStatus 校验状态
     */
    public void setVerifyStatus(String verifyStatus) { this.verifyStatus = verifyStatus; }

    /**
     * 获取校验说明。
     *
     * @return 校验说明
     */
    public String getVerifyMessage() { return verifyMessage; }

    /**
     * 设置校验说明。
     *
     * @param verifyMessage 校验说明
     */
    public void setVerifyMessage(String verifyMessage) { this.verifyMessage = verifyMessage; }

    /**
     * 获取清理状态。
     *
     * @return 清理状态
     */
    public String getCleanStatus() { return cleanStatus; }

    /**
     * 设置清理状态。
     *
     * @param cleanStatus 清理状态
     */
    public void setCleanStatus(String cleanStatus) { this.cleanStatus = cleanStatus; }

    /**
     * 获取清理数量。
     *
     * @return 清理数量
     */
    public Integer getCleanCount() { return cleanCount; }

    /**
     * 设置清理数量。
     *
     * @param cleanCount 清理数量
     */
    public void setCleanCount(Integer cleanCount) { this.cleanCount = cleanCount; }

    /**
     * 获取已成功提交处理的 Clean 条件值数量。
     *
     * @return 清理进度偏移量
     */
    public Integer getCleanOffset() { return cleanOffset; }

    /**
     * 设置已成功提交处理的 Clean 条件值数量。
     *
     * @param cleanOffset 清理进度偏移量
     */
    public void setCleanOffset(Integer cleanOffset) { this.cleanOffset = cleanOffset; }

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
