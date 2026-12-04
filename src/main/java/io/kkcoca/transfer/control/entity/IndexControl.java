package io.kkcoca.transfer.control.entity;

import io.kkcoca.transfer.control.enums.IndexControlStatus;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * 目标库索引控制记录，记录同步窗口内需要删除和恢复的索引定义。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public class IndexControl {

    /** 控制记录 ID。 */
    private Long id;
    /** 控制状态。 */
    private IndexControlStatus status;
    /** 索引定义数量。 */
    private int indexCount;
    /** 删除成功数量。 */
    private int droppedCount;
    /** 恢复成功数量。 */
    private int restoredCount;
    /** 失败原因。 */
    private String failReason;
    /** 创建时间。 */
    private Date createTime;
    /** 更新时间。 */
    private Date updateTime;
    /** 索引定义明细。 */
    private List<IndexDefinition> indexes = new ArrayList<IndexDefinition>();

    /**
     * 获取控制记录 ID。
     *
     * @return 控制记录 ID
     */
    public Long getId() {
        return id;
    }

    /**
     * 设置控制记录 ID。
     *
     * @param id 控制记录 ID
     */
    public void setId(Long id) {
        this.id = id;
    }

    /**
     * 获取控制状态。
     *
     * @return 控制状态
     */
    public IndexControlStatus getStatus() {
        return status;
    }

    /**
     * 设置控制状态。
     *
     * @param status 控制状态
     */
    public void setStatus(IndexControlStatus status) {
        this.status = status;
    }

    /**
     * 获取索引定义数量。
     *
     * @return 索引数量
     */
    public int getIndexCount() {
        return indexCount;
    }

    /**
     * 设置索引定义数量。
     *
     * @param indexCount 索引数量
     */
    public void setIndexCount(int indexCount) {
        this.indexCount = indexCount;
    }

    /**
     * 获取删除成功数量。
     *
     * @return 删除成功数量
     */
    public int getDroppedCount() {
        return droppedCount;
    }

    /**
     * 设置删除成功数量。
     *
     * @param droppedCount 删除成功数量
     */
    public void setDroppedCount(int droppedCount) {
        this.droppedCount = droppedCount;
    }

    /**
     * 获取恢复成功数量。
     *
     * @return 恢复成功数量
     */
    public int getRestoredCount() {
        return restoredCount;
    }

    /**
     * 设置恢复成功数量。
     *
     * @param restoredCount 恢复成功数量
     */
    public void setRestoredCount(int restoredCount) {
        this.restoredCount = restoredCount;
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
     * 获取创建时间。
     *
     * @return 创建时间
     */
    public Date getCreateTime() {
        return createTime;
    }

    /**
     * 设置创建时间。
     *
     * @param createTime 创建时间
     */
    public void setCreateTime(Date createTime) {
        this.createTime = createTime;
    }

    /**
     * 获取更新时间。
     *
     * @return 更新时间
     */
    public Date getUpdateTime() {
        return updateTime;
    }

    /**
     * 设置更新时间。
     *
     * @param updateTime 更新时间
     */
    public void setUpdateTime(Date updateTime) {
        this.updateTime = updateTime;
    }

    /**
     * 获取索引明细。
     *
     * @return 只读索引明细
     */
    public List<IndexDefinition> getIndexes() {
        return Collections.unmodifiableList(indexes);
    }

    /**
     * 设置索引明细。
     *
     * @param indexes 索引明细
     */
    public void setIndexes(List<IndexDefinition> indexes) {
        this.indexes = CollectionUtils.isEmpty(indexes) ? new ArrayList<IndexDefinition>() : new ArrayList<IndexDefinition>(indexes);
    }

    /**
     * 目标库单个索引定义。
     *
     * @author by AI.Coding
     * @date 2026-07-08
     */
    public static class IndexDefinition {
        /** 表名。 */
        private String tableName;
        /** 索引名。 */
        private String indexName;
        /** 是否唯一索引。 */
        private boolean unique;
        /** 索引字段。 */
        private List<String> columns = new ArrayList<String>();

        /**
         * 创建空索引明细，供 JSON 反序列化使用。
         */
        public IndexDefinition() {
        }

        /**
         * 创建索引明细。
         *
         * @param tableName 表名
         * @param indexName 索引名
         * @param unique 是否唯一索引
         * @param columns 索引字段
         */
        public IndexDefinition(String tableName, String indexName, boolean unique, List<String> columns) {
            this.tableName = tableName;
            this.indexName = indexName;
            this.unique = unique;
            this.columns = CollectionUtils.isEmpty(columns) ? new ArrayList<String>() : new ArrayList<String>(columns);
        }

        /**
         * 获取表名。
         *
         * @return 表名
         */
        public String getTableName() {
            return tableName;
        }

        /**
         * 设置表名。
         *
         * @param tableName 表名
         */
        public void setTableName(String tableName) {
            this.tableName = tableName;
        }

        /**
         * 获取索引名。
         *
         * @return 索引名
         */
        public String getIndexName() {
            return indexName;
        }

        /**
         * 设置索引名。
         *
         * @param indexName 索引名
         */
        public void setIndexName(String indexName) {
            this.indexName = indexName;
        }

        /**
         * 判断是否唯一索引。
         *
         * @return true 表示唯一索引
         */
        public boolean isUnique() {
            return unique;
        }

        /**
         * 设置是否唯一索引。
         *
         * @param unique 是否唯一索引
         */
        public void setUnique(boolean unique) {
            this.unique = unique;
        }

        /**
         * 获取索引字段。
         *
         * @return 只读索引字段
         */
        public List<String> getColumns() {
            return Collections.unmodifiableList(columns);
        }

        /**
         * 设置索引字段。
         *
         * @param columns 索引字段
         */
        public void setColumns(List<String> columns) {
            this.columns = CollectionUtils.isEmpty(columns) ? new ArrayList<String>() : new ArrayList<String>(columns);
        }
    }
}