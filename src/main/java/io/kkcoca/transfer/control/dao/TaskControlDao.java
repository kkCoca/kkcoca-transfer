package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.TaskControl;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.namedparam.BeanPropertySqlParameterSource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.List;

/**
 * 数据转储任务控制 DAO。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class TaskControlDao {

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
     * 新增任务控制记录。
     *
     * @param task 任务控制记录
     */
    public void save(TaskControl task) {
        String sql = "insert into DT_TRANSFER_TASK(ID,TASK_NAME,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,FILTER_CONDITION,TOTAL_BATCH_COUNT,SUCCESS_BATCH_COUNT,FAILED_BATCH_COUNT,STATUS,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME) "
                + "values(:id,:taskName,:module,:rootTable,:rootObjectType,:filterCondition,:totalBatchCount,:successBatchCount,:failedBatchCount,:status,:failReason,:startTime,:endTime,:createTime,:updateTime)";
        jdbcTemplate.update(sql, new BeanPropertySqlParameterSource(task));
    }

    /**
     * 根据任务 ID 查询任务控制记录。
     *
     * @param taskId 任务 ID
     * @return 任务控制记录
     */
    public TaskControl get(Long taskId) {
        String sql = "select ID,TASK_NAME,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,FILTER_CONDITION,TOTAL_BATCH_COUNT,SUCCESS_BATCH_COUNT,FAILED_BATCH_COUNT,STATUS,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME from DT_TRANSFER_TASK where ID=:id";
        List<TaskControl> tasks = jdbcTemplate.query(sql, new MapSqlParameterSource("id", taskId), new BeanPropertyRowMapper<TaskControl>(TaskControl.class));
        return tasks.isEmpty() ? null : tasks.get(0);
    }

    /**
     * 更新任务总批次数。
     *
     * @param taskId 任务 ID
     * @param totalBatchCount 总批次数
     * @return 是否更新成功
     */
    public boolean updateTotalBatchCount(Long taskId, int totalBatchCount) {
        String sql = "update DT_TRANSFER_TASK set TOTAL_BATCH_COUNT=:totalBatchCount,UPDATE_TIME=:updateTime where ID=:id";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", taskId);
        params.addValue("totalBatchCount", totalBatchCount);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 递增任务成功批次数。
     *
     * @param taskId 任务 ID
     * @param count 递增数量
     * @return 是否更新成功
     */
    public boolean increaseSuccessBatchCount(Long taskId, int count) {
        String sql = "update DT_TRANSFER_TASK set SUCCESS_BATCH_COUNT=COALESCE(SUCCESS_BATCH_COUNT,0)+:count,UPDATE_TIME=:updateTime where ID=:id";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", taskId);
        params.addValue("count", count);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 递增任务失败批次数。
     *
     * @param taskId 任务 ID
     * @param count 递增数量
     * @return 是否更新成功
     */
    public boolean increaseFailedBatchCount(Long taskId, int count) {
        String sql = "update DT_TRANSFER_TASK set FAILED_BATCH_COUNT=COALESCE(FAILED_BATCH_COUNT,0)+:count,UPDATE_TIME=:updateTime where ID=:id";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", taskId);
        params.addValue("count", count);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 按批次当前终态绝对对账任务成功和失败批次数。
     * <p>
     * 绝对值写入可保证同一任务被重复或并发汇总时保持幂等，避免基于旧快照的增量重复累计。
     *
     * @param taskId 任务 ID
     * @param expectedSuccessBatchCount 预期旧成功批次数
     * @param expectedFailedBatchCount 预期旧失败批次数
     * @param successBatchCount 新成功批次数
     * @param failedBatchCount 新最终失败批次数
     * @return 是否命中旧快照并更新成功
     */
    public boolean updateBatchCounts(Long taskId, int expectedSuccessBatchCount,
            int expectedFailedBatchCount, int successBatchCount, int failedBatchCount) {
        String sql = "update DT_TRANSFER_TASK set SUCCESS_BATCH_COUNT=:successBatchCount,"
                + "FAILED_BATCH_COUNT=:failedBatchCount,UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS='RUNNING' "
                + "and COALESCE(SUCCESS_BATCH_COUNT,0)=:expectedSuccessBatchCount "
                + "and COALESCE(FAILED_BATCH_COUNT,0)=:expectedFailedBatchCount";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", taskId);
        params.addValue("expectedSuccessBatchCount", expectedSuccessBatchCount);
        params.addValue("expectedFailedBatchCount", expectedFailedBatchCount);
        params.addValue("successBatchCount", successBatchCount);
        params.addValue("failedBatchCount", failedBatchCount);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 查询 TaskEngine 可执行任务。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行任务列表
     */
    public List<TaskControl> listExecutableTasks(int maxRetryCount, int limit) {
        // 兼容旧调用方：默认使用 60 分钟 RUNNING 超时边界
        java.sql.Timestamp runningTimeoutBefore = new java.sql.Timestamp(System.currentTimeMillis() - 60L * 60L * 1000L);
        return listExecutableTasks(runningTimeoutBefore, maxRetryCount, limit);
    }

    /**
     * 查询 TaskEngine 可执行任务。
     *
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行任务列表
     */
    public List<TaskControl> listExecutableTasks(java.sql.Timestamp runningTimeoutBefore, int maxRetryCount, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select distinct T.ID,T.TASK_NAME,T.MODULE,T.ROOT_TABLE,T.ROOT_OBJECT_TYPE,T.FILTER_CONDITION,T.TOTAL_BATCH_COUNT,T.SUCCESS_BATCH_COUNT,T.FAILED_BATCH_COUNT,T.STATUS,T.FAIL_REASON,T.START_TIME,T.END_TIME,T.CREATE_TIME,T.UPDATE_TIME "
                + "from DT_TRANSFER_TASK T where T.STATUS='READY' or (T.STATUS='RUNNING' and ("
                + "exists (select 1 from DT_TRANSFER_BATCH B where B.TASK_ID=T.ID and (B.STATUS='READY' "
                + "or (B.STATUS='FAILED' and B.FAIL_STAGE in ('SYNC','VERIFY','INLINE_CLEAN','STATUS_UPDATE') "
                + "and COALESCE(B.RETRY_COUNT,0)<?) "
                + "or (B.STATUS='RUNNING' and B.CLAIM_TIME<?) "
                + "or ((B.STATUS='SYNC_DONE' or B.STATUS='CLEAN_DONE') "
                + "and (B.UPDATE_TIME is null or B.UPDATE_TIME<?)))) "
                + "or (exists (select 1 from DT_TRANSFER_BATCH BT where BT.TASK_ID=T.ID) "
                + "and not exists (select 1 from DT_TRANSFER_BATCH BN where BN.TASK_ID=T.ID and (BN.STATUS is null "
                + "or BN.STATUS not in ('DONE','FAILED') "
                + "or (BN.STATUS='FAILED' and BN.FAIL_STAGE in ('SYNC','VERIFY','CLEAN','INLINE_CLEAN','STATUS_UPDATE') and COALESCE(BN.RETRY_COUNT,0)<?)))) "
                + ")) order by T.CREATE_TIME asc,T.ID asc");
            // 控制单轮可执行任务数量，避免调度循环无界扫描全量任务。
            statement.setMaxRows(maxRows);
            statement.setObject(1, maxRetryCount);
            // 超时 RUNNING 无论是否还能重试都必须被 TaskEngine 发现并收敛为 FAILED。
            statement.setTimestamp(2, runningTimeoutBefore);
            statement.setTimestamp(3, runningTimeoutBefore);
            // 全部 Batch 已终态但 Task 仍为 RUNNING 时重新进入汇总，恢复进程崩溃丢失的内存完成通知。
            statement.setObject(4, maxRetryCount);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<TaskControl> tasks = new java.util.ArrayList<TaskControl>();
            BeanPropertyRowMapper<TaskControl> mapper = new BeanPropertyRowMapper<TaskControl>(TaskControl.class);
            int rowNum = 0;
            while (resultSet.next()) {
                tasks.add(mapper.mapRow(resultSet, rowNum++));
            }
            return tasks;
        });
    }

    /**
     * 条件更新任务状态。
     *
     * @param taskId 任务 ID
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    public boolean updateStatus(Long taskId, String fromStatus, String toStatus, String failReason) {
        String sql = "update DT_TRANSFER_TASK set STATUS=:toStatus,FAIL_REASON=:failReason,UPDATE_TIME=:updateTime where ID=:id and STATUS=:fromStatus";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", taskId);
        params.addValue("fromStatus", fromStatus);
        params.addValue("toStatus", toStatus);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }
}
