package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.ItemControl;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.namedparam.BeanPropertySqlParameterSource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.util.List;

/**
 * 数据转储对象明细控制 DAO。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class ItemControlDao {

    /** 源库命名参数 JDBC 模板。 */
    private NamedParameterJdbcTemplate jdbcTemplate;

    /**
     * 设置源库数据源。
     *
     * @param dataSource 源库数据源
     */
    public void setDataSource(DataSource dataSource) {
        this.jdbcTemplate = new NamedParameterJdbcTemplate(dataSource);
    }

    /**
     * 新增对象明细控制记录。
     *
     * @param item 对象明细控制记录
     */
    public void save(ItemControl item) {
        String sql = "insert into DT_TRANSFER_ITEM(ID,TASK_ID,BATCH_ID,OBJECT_TYPE,TABLE_NAME,OBJECT_IDS,FILTER_PROPERTY,FILTER_VALUES,READ_COUNT,WRITE_COUNT,SYNC_STATUS,VERIFY_STATUS,VERIFY_MESSAGE,CLEAN_STATUS,CLEAN_COUNT,CLEAN_OFFSET,FAIL_REASON,RETRY_COUNT,CREATE_TIME,UPDATE_TIME) "
                + "values(:id,:taskId,:batchId,:objectType,:tableName,:objectIds,:filterColumn,:filterValues,:readCount,:writeCount,:syncStatus,:verifyStatus,:verifyMessage,:cleanStatus,:cleanCount,:cleanOffset,:failReason,:retryCount,:createTime,:updateTime)";
        jdbcTemplate.update(sql, new BeanPropertySqlParameterSource(item));
    }

    /**
     * 查询批次下的对象明细控制记录。
     *
     * @param batchId 批次 ID
     * @return 对象明细列表
     */
    public List<ItemControl> listByBatchId(Long batchId) {
        // 控制表沿用历史物理列 FILTER_PROPERTY，仅在读取时映射为当前 Java 语义 FILTER_COLUMN。
        String sql = "select ID,TASK_ID,BATCH_ID,OBJECT_TYPE,TABLE_NAME,OBJECT_IDS,FILTER_PROPERTY AS FILTER_COLUMN,FILTER_VALUES,READ_COUNT,WRITE_COUNT,SYNC_STATUS,VERIFY_STATUS,VERIFY_MESSAGE,CLEAN_STATUS,CLEAN_COUNT,CLEAN_OFFSET,FAIL_REASON,RETRY_COUNT,CREATE_TIME,UPDATE_TIME from DT_TRANSFER_ITEM where BATCH_ID=:batchId order by ID";
        return jdbcTemplate.query(sql, new MapSqlParameterSource("batchId", batchId), new BeanPropertyRowMapper<ItemControl>(ItemControl.class));
    }

    /**
     * 按批次和对象类型查询对象明细控制记录。
     *
     * @param batchId 批次 ID
     * @param objectType 对象类型
     * @return 对象明细列表
     */
    public List<ItemControl> listByBatchIdAndObjectType(Long batchId, String objectType) {
        // 控制表沿用历史物理列 FILTER_PROPERTY，仅在读取时映射为当前 Java 语义 FILTER_COLUMN。
        String sql = "select ID,TASK_ID,BATCH_ID,OBJECT_TYPE,TABLE_NAME,OBJECT_IDS,FILTER_PROPERTY AS FILTER_COLUMN,FILTER_VALUES,READ_COUNT,WRITE_COUNT,SYNC_STATUS,VERIFY_STATUS,VERIFY_MESSAGE,CLEAN_STATUS,CLEAN_COUNT,CLEAN_OFFSET,FAIL_REASON,RETRY_COUNT,CREATE_TIME,UPDATE_TIME from DT_TRANSFER_ITEM where BATCH_ID=:batchId and OBJECT_TYPE=:objectType order by ID";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("batchId", batchId);
        params.addValue("objectType", objectType);
        return jdbcTemplate.query(sql, params, new BeanPropertyRowMapper<ItemControl>(ItemControl.class));
    }

    /**
     * 更新对象同步结果。
     *
     * @param itemId 对象明细 ID
     * @param readCount 读取数量
     * @param writeCount 写入数量
     * @param syncStatus 同步状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    public boolean updateSyncResult(Long itemId, int readCount, int writeCount, String syncStatus, String failReason) {
        String sql = "update DT_TRANSFER_ITEM set READ_COUNT=:readCount,WRITE_COUNT=:writeCount,SYNC_STATUS=:syncStatus,FAIL_REASON=:failReason,UPDATE_TIME=:updateTime where ID=:id";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", itemId);
        params.addValue("readCount", readCount);
        params.addValue("writeCount", writeCount);
        params.addValue("syncStatus", syncStatus);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 更新对象校验结果。
     *
     * @param itemId 对象明细 ID
     * @param verifyStatus 校验状态
     * @param verifyMessage 校验说明
     * @return 是否更新成功
     */
    public boolean updateVerifyResult(Long itemId, String verifyStatus, String verifyMessage) {
        String sql = "update DT_TRANSFER_ITEM set VERIFY_STATUS=:verifyStatus,VERIFY_MESSAGE=:verifyMessage,UPDATE_TIME=:updateTime where ID=:id";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", itemId);
        params.addValue("verifyStatus", verifyStatus);
        params.addValue("verifyMessage", verifyMessage);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 更新对象清理结果。
     *
     * @param itemId 对象明细 ID
     * @param cleanCount 清理数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    public boolean updateCleanResult(Long itemId, int cleanCount, String cleanStatus, String failReason) {
        String sql = "update DT_TRANSFER_ITEM set CLEAN_COUNT=:cleanCount,CLEAN_STATUS=:cleanStatus,FAIL_REASON=:failReason,"
                + "RETRY_COUNT=case when :cleanStatus='FAILED' then COALESCE(RETRY_COUNT,0)+1 else COALESCE(RETRY_COUNT,0) end,UPDATE_TIME=:updateTime where ID=:id";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", itemId);
        params.addValue("cleanCount", cleanCount);
        params.addValue("cleanStatus", cleanStatus);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 按 Clean 批次 owner 条件更新对象清理结果。
     *
     * @param itemId 对象明细 ID
     * @param batchId 批次 ID
     * @param workerId Clean owner
     * @param claimTime Clean 领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @param cleanCount 清理数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 当前 owner 是否成功更新
     */
    public boolean updateCleanResultByOwner(Long itemId, Long batchId, String workerId, Timestamp claimTime,
            String ownerStatus, int cleanCount, String cleanStatus, String failReason) {
        // owner 与 Item 更新必须在同一条 SQL 中判断，避免先检查后更新之间被新 Clean worker 抢占。
        String sql = "update DT_TRANSFER_ITEM set CLEAN_COUNT=:cleanCount,CLEAN_STATUS=:cleanStatus,"
                + "FAIL_REASON=:failReason,RETRY_COUNT=case when :cleanStatus='FAILED' "
                + "then COALESCE(RETRY_COUNT,0)+1 else COALESCE(RETRY_COUNT,0) end,UPDATE_TIME=:updateTime "
                + "where ID=:id and BATCH_ID=:batchId and exists (select 1 from DT_TRANSFER_BATCH "
                + "where ID=:batchId and STATUS=:ownerStatus and WORKER_ID=:workerId and CLAIM_TIME=:claimTime)";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", itemId);
        params.addValue("batchId", batchId);
        params.addValue("workerId", workerId);
        params.addValue("claimTime", claimTime);
        params.addValue("ownerStatus", ownerStatus);
        params.addValue("cleanCount", cleanCount);
        params.addValue("cleanStatus", cleanStatus);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 按预期进度原子更新对象清理检查点。
     *
     * @param itemId 对象明细 ID
     * @param expectedOffset 更新前进度
     * @param cleanOffset 更新后进度
     * @param cleanCount 累计实际删除数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    public boolean updateCleanProgress(Long itemId, int expectedOffset, int cleanOffset,
            int cleanCount, String cleanStatus, String failReason) {
        String sql = "update DT_TRANSFER_ITEM set CLEAN_OFFSET=:cleanOffset,CLEAN_COUNT=:cleanCount,"
                + "CLEAN_STATUS=:cleanStatus,FAIL_REASON=:failReason,UPDATE_TIME=:updateTime "
                + "where ID=:id and COALESCE(CLEAN_OFFSET,0)=:expectedOffset";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", itemId);
        params.addValue("expectedOffset", expectedOffset);
        params.addValue("cleanOffset", cleanOffset);
        params.addValue("cleanCount", cleanCount);
        params.addValue("cleanStatus", cleanStatus);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }
}
