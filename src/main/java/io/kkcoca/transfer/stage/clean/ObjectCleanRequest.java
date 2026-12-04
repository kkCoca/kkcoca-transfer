package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;

/**
 * 数据转储对象清理请求，承载单个 item 的清理范围。
 *
 * @author by AI.Coding
 * @date 2026-05-26
 */
public class ObjectCleanRequest {

    /** 当前清理的Item账本对象。 */
    private ItemControl item;
    /** 单个事务最多处理的清理条件数量。 */
    private int transactionSize;

    /** 对象明细 ID。 */
    private Long itemId;
    /** 所属批次 ID，用于异步 Clean 统计和账本定位。 */
    private Long batchId;
    /** 对象类型。 */
    private String objectType;
    /** 物理表名。 */
    private String tableName;
    /** 对象 ID 集合文本。 */
    private String objectIds;
    /** 本次同步使用的数据库过滤列。 */
    private String filterColumn;
    /** 当前事务处理的过滤值集合文本。 */
    private String filterValues;

    /**
     * 从 item 创建清理请求。
     *
     * @param item 对象明细控制记录
     * @return 清理请求
     */
    public static ObjectCleanRequest fromItem(ItemControl item) {
        return fromItem(item, 0);
    }

    /**
     * 从 item 创建分段清理请求。
     *
     * @param item 对象明细控制记录
     * @param transactionSize 单个事务最多处理的清理条件数量
     * @return 清理请求
     */
    public static ObjectCleanRequest fromItem(ItemControl item, int transactionSize) {
        ObjectCleanRequest request = new ObjectCleanRequest();
        request.setItem(item);
        request.setTransactionSize(transactionSize);
        request.setItemId(item.getId());
        // Inline 与独立调度清理共用请求模型，批次 ID 用于统一归集对象清理耗时。
        request.setBatchId(item.getBatchId());
        request.setObjectType(item.getObjectType());
        request.setTableName(item.getTableName());
        request.setObjectIds(item.getObjectIds());
        request.setFilterColumn(item.getFilterColumn());
        request.setFilterValues(item.getFilterValues());
        return request;
    }

    /** 获取当前Item账本对象。 */
    public ItemControl getItem() { return item; }
    /** 设置当前Item账本对象。 */
    public void setItem(ItemControl item) { this.item = item; }
    /** 获取单事务清理条件数量。 */
    public int getTransactionSize() { return transactionSize; }
    /** 设置单事务清理条件数量。 */
    public void setTransactionSize(int transactionSize) { this.transactionSize = transactionSize; }

    /** 获取对象明细 ID。 */
    public Long getItemId() { return itemId; }
    /** 设置对象明细 ID。 */
    public void setItemId(Long itemId) { this.itemId = itemId; }
    /** 获取所属批次 ID。 */
    public Long getBatchId() { return batchId; }
    /** 设置所属批次 ID。 */
    public void setBatchId(Long batchId) { this.batchId = batchId; }
    /** 获取对象类型。 */
    public String getObjectType() { return objectType; }
    /** 设置对象类型。 */
    public void setObjectType(String objectType) { this.objectType = objectType; }
    /** 获取物理表名。 */
    public String getTableName() { return tableName; }
    /** 设置物理表名。 */
    public void setTableName(String tableName) { this.tableName = tableName; }
    /** 获取对象 ID 集合文本。 */
    public String getObjectIds() { return objectIds; }
    /** 设置对象 ID 集合文本。 */
    public void setObjectIds(String objectIds) { this.objectIds = objectIds; }
    /** 获取本次同步使用的数据库过滤列。 */
    public String getFilterColumn() { return filterColumn; }
    /** 设置本次同步使用的数据库过滤列。 */
    public void setFilterColumn(String filterColumn) { this.filterColumn = filterColumn; }
    /** 获取当前事务处理的过滤值集合文本。 */
    public String getFilterValues() { return filterValues; }
    /** 设置当前事务处理的过滤值集合文本。 */
    public void setFilterValues(String filterValues) { this.filterValues = filterValues; }
}
