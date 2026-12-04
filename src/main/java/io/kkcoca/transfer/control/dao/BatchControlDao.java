package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.BatchControl;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.BeanPropertySqlParameterSource;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;

/**
 * 数据转储批次控制 DAO。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class BatchControlDao {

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
     * 新增批次控制记录。
     *
     * @param batch 批次控制记录
     */
    public void save(BatchControl batch) {
        String sql = "insert into DT_TRANSFER_BATCH(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME) "
                + "values(:id,:taskId,:batchNo,:module,:rootTable,:rootObjectType,:rootIds,:batchSize,:status,:retryCount,:workerId,:claimTime,:failStage,:failReason,:startTime,:endTime,:createTime,:updateTime)";
        jdbcTemplate.update(sql, new BeanPropertySqlParameterSource(batch));
    }

    /**
     * 根据批次 ID 查询批次控制记录。
     *
     * @param batchId 批次 ID
     * @return 批次控制记录
     */
    public BatchControl get(Long batchId) {
        String sql = "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME from DT_TRANSFER_BATCH where ID=:id";
        List<BatchControl> batches = jdbcTemplate.query(sql, new MapSqlParameterSource("id", batchId),
                new BeanPropertyRowMapper<BatchControl>(BatchControl.class));
        return batches.isEmpty() ? null : batches.get(0);
    }

    /**
     * 查询任务下的批次控制记录。
     *
     * @param taskId 任务 ID
     * @return 批次控制记录列表
     */
    public List<BatchControl> listByTaskId(Long taskId) {
        String sql = "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME from DT_TRANSFER_BATCH where TASK_ID=:taskId order by BATCH_NO";
        return jdbcTemplate.query(sql, new MapSqlParameterSource("taskId", taskId), new BeanPropertyRowMapper<BatchControl>(BatchControl.class));
    }

    /**
     * 查询任务汇总所需的批次字段。
     *
     * @param taskId 任务 ID
     * @return 仅包含状态、失败阶段和重试次数的批次列表
     */
    public List<BatchControl> listSummaryByTaskId(Long taskId) {
        String sql = "select STATUS,FAIL_STAGE,RETRY_COUNT from DT_TRANSFER_BATCH where TASK_ID=:taskId";
        return jdbcTemplate.query(sql, new MapSqlParameterSource("taskId", taskId),
                new BeanPropertyRowMapper<BatchControl>(BatchControl.class));
    }

    /**
     * 查询任务下指定状态的批次控制记录。
     *
     * @param taskId 任务 ID
     * @param status 批次状态
     * @return 批次控制记录列表
     */
    public List<BatchControl> listByTaskIdAndStatus(Long taskId, String status) {
        String sql = "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME from DT_TRANSFER_BATCH where TASK_ID=:taskId and STATUS=:status order by BATCH_NO";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("taskId", taskId);
        params.addValue("status", status);
        return jdbcTemplate.query(sql, params, new BeanPropertyRowMapper<BatchControl>(BatchControl.class));
    }

    /**
     * 条件更新批次状态。
     *
     * @param batchId 批次 ID
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failStage 失败阶段
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    public boolean updateStatus(Long batchId, String fromStatus, String toStatus, String failStage, String failReason) {
        String sql = "update DT_TRANSFER_BATCH set STATUS=:toStatus,FAIL_STAGE=:failStage,FAIL_REASON=:failReason,RETRY_COUNT=COALESCE(RETRY_COUNT,0),UPDATE_TIME=:updateTime where ID=:id and STATUS=:fromStatus";
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", batchId);
        params.addValue("fromStatus", fromStatus);
        params.addValue("toStatus", toStatus);
        params.addValue("failStage", failStage);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 查询可领取批次候选。
     *
     * @param taskId 任务 ID
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可领取批次候选
     */
    public List<BatchControl> listClaimCandidates(Long taskId, Timestamp runningTimeoutBefore,
            int maxRetryCount, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME "
                            + "from DT_TRANSFER_BATCH where TASK_ID=? and (STATUS='READY' or (STATUS='FAILED' "
                            + "and FAIL_STAGE in ('SYNC','VERIFY','INLINE_CLEAN','STATUS_UPDATE') "
                            + "and COALESCE(RETRY_COUNT,0)<?) "
                            + "or (STATUS='RUNNING' and CLAIM_TIME<?) "
                            + "or ((STATUS='SYNC_DONE' or STATUS='CLEAN_DONE') "
                            + "and (UPDATE_TIME is null or UPDATE_TIME<?))) order by BATCH_NO");
            // 调度候选必须在单次 Statement 上限行，避免大任务扫描出无界结果集。
            statement.setMaxRows(maxRows);
            statement.setObject(1, taskId);
            statement.setObject(2, maxRetryCount);
            // 超时执行态必须先收敛为 FAILED，重试上限只在 FAILED 重新领取时判断。
            statement.setObject(3, runningTimeoutBefore);
            statement.setObject(4, runningTimeoutBefore);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<BatchControl> batches = new java.util.ArrayList<BatchControl>();
            BeanPropertyRowMapper<BatchControl> mapper = new BeanPropertyRowMapper<BatchControl>(BatchControl.class);
            int rowNum = 0;
            while (resultSet.next()) {
                batches.add(mapper.mapRow(resultSet, rowNum++));
            }
            return batches;
        });
    }

    /**
     * 查询 TaskEngine 可执行批次候选。
     *
     * @param taskId 任务 ID
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行批次候选
     */
    public List<BatchControl> listExecutableClaimCandidates(Long taskId, int maxRetryCount, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME "
                            + "from DT_TRANSFER_BATCH where TASK_ID=? and (STATUS='READY' or (STATUS='FAILED' and FAIL_STAGE in ('SYNC','VERIFY','CLEAN','INLINE_CLEAN','STATUS_UPDATE') and COALESCE(RETRY_COUNT,0)<?)) order by BATCH_NO");
            // 统一可重试失败阶段集合，包含 STATUS_UPDATE。本阶段只领取 READY/FAILED，不纳入 RUNNING 超时恢复候选。
            statement.setMaxRows(maxRows);
            statement.setObject(1, taskId);
            statement.setObject(2, maxRetryCount);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<BatchControl> batches = new java.util.ArrayList<BatchControl>();
            BeanPropertyRowMapper<BatchControl> mapper = new BeanPropertyRowMapper<BatchControl>(BatchControl.class);
            int rowNum = 0;
            while (resultSet.next()) {
                batches.add(mapper.mapRow(resultSet, rowNum++));
            }
            return batches;
        });
    }

    /**
     * 判断是否存在仍处于执行链路中的活跃批次。
     * <p>
     * 该查询不使用 RUNNING 超时边界，专门用于数据源刷新前判断是否可以关闭旧连接池。
     *
     * @return true 表示存在活跃批次
     */
    public boolean hasActiveBatches() {
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID from DT_TRANSFER_BATCH where STATUS in ('RUNNING','SYNC_DONE','VERIFY_DONE','CLEANING','CLEAN_DONE')");
            // 只需要判断存在性，限制 1 行避免扫描出无用结果集。
            statement.setMaxRows(1);
            return statement;
        };
        ResultSetExtractor<Boolean> extractor = resultSet -> resultSet.next();
        return Boolean.TRUE.equals(jdbcTemplate.getJdbcTemplate().query(statementCreator, extractor));
    }

    /**
     * 判断是否仍有 Sync 写入线程持有的 RUNNING 批次。
     *
     * @return true 表示最后一波 Sync 尚未完成
     */
    public boolean hasRunningSyncBatches() {
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID from DT_TRANSFER_BATCH where STATUS='RUNNING'");
            // 尾阶段只关心是否存在，避免扫描和返回无用的批次明细。
            statement.setMaxRows(1);
            return statement;
        };
        ResultSetExtractor<Boolean> extractor = resultSet -> resultSet.next();
        return Boolean.TRUE.equals(jdbcTemplate.getJdbcTemplate().query(statementCreator, extractor));
    }

    /**
     * 领取 READY 批次。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @return 是否领取成功
     */
    public boolean claimReadyBatch(Long batchId, String workerId, Timestamp claimTime) {
        String sql = "update DT_TRANSFER_BATCH set STATUS='RUNNING',WORKER_ID=:workerId,CLAIM_TIME=:claimTime,START_TIME=:claimTime,UPDATE_TIME=:updateTime where ID=:id and STATUS='READY'";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 重新领取超时阶段断点，保持状态不变并刷新 owner。
     *
     * @param batchId 批次 ID
     * @param status 当前阶段断点状态
     * @param workerId 新执行节点标识
     * @param claimTime 新领取时间
     * @param updateTimeoutBefore 断点更新时间超时边界
     * @return 是否领取成功
     */
    public boolean claimResumableBatch(Long batchId, String status, String workerId,
            Timestamp claimTime, Timestamp updateTimeoutBefore) {
        String sql = "update DT_TRANSFER_BATCH set WORKER_ID=:workerId,CLAIM_TIME=:claimTime,"
                + "UPDATE_TIME=:updateTime where ID=:id and STATUS=:status "
                + "and (UPDATE_TIME is null or UPDATE_TIME<:updateTimeoutBefore)";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("status", status);
        params.addValue("updateTimeoutBefore", updateTimeoutBefore);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 将 FAILED 批次恢复为 READY。
     *
     * @param batchId 批次 ID
     * @param maxRetryCount 最大重试次数
     * @return 是否恢复成功
     */
    public boolean retryFailedBatchToReady(Long batchId, int maxRetryCount) {
        String sql = "update DT_TRANSFER_BATCH set STATUS='READY',WORKER_ID=null,CLAIM_TIME=null,FAIL_STAGE=null,FAIL_REASON=null,RETRY_COUNT=COALESCE(RETRY_COUNT,0)+1,UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS='FAILED' and FAIL_STAGE in ('SYNC','VERIFY','CLEAN','INLINE_CLEAN','STATUS_UPDATE') and COALESCE(RETRY_COUNT,0)<:maxRetryCount";
        MapSqlParameterSource params = new MapSqlParameterSource("id", batchId);
        params.addValue("maxRetryCount", maxRetryCount);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 按失败阶段恢复 FAILED 批次并直接领取。
     *
     * @param batchId 批次 ID
     * @param failStage 失败阶段
     * @param resumeStatus 恢复状态
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param maxRetryCount 最大重试次数
     * @return 是否领取成功
     */
    public boolean claimFailedBatchForRetry(Long batchId, String failStage, String resumeStatus,
            String workerId, Timestamp claimTime, int maxRetryCount) {
        String sql = "update DT_TRANSFER_BATCH set STATUS=:resumeStatus,WORKER_ID=:workerId,CLAIM_TIME=:claimTime,FAIL_STAGE=null,FAIL_REASON=null,RETRY_COUNT=COALESCE(RETRY_COUNT,0)+1,UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS='FAILED' and FAIL_STAGE=:failStage and COALESCE(RETRY_COUNT,0)<:maxRetryCount";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("failStage", failStage);
        params.addValue("resumeStatus", resumeStatus);
        params.addValue("maxRetryCount", maxRetryCount);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }
    /**
     * 按领取信息条件更新批次状态。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failStage 失败阶段
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    public boolean updateStatusByOwner(Long batchId, String workerId, Timestamp claimTime, String fromStatus, String toStatus,
            String failStage, String failReason) {
        String sql = "update DT_TRANSFER_BATCH set STATUS=:toStatus,FAIL_STAGE=:failStage,FAIL_REASON=:failReason,UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS=:fromStatus and WORKER_ID=:workerId and CLAIM_TIME=:claimTime";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("fromStatus", fromStatus);
        params.addValue("toStatus", toStatus);
        params.addValue("failStage", failStage);
        params.addValue("failReason", failReason);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 按指定状态和 owner 刷新批次心跳。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @return 是否仍由当前 owner 持有并成功刷新
     */
    public boolean touchBatchHeartbeatByOwner(Long batchId, String workerId, Timestamp claimTime,
            String ownerStatus) {
        String sql = "update DT_TRANSFER_BATCH set UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS=:ownerStatus and WORKER_ID=:workerId and CLAIM_TIME=:claimTime";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("ownerStatus", ownerStatus);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        if (jdbcTemplate.update(sql, params) > 0) {
            return true;
        }
        // MySQL DATETIME 只有秒精度，useAffectedRows=true 时同秒心跳可能因值未变化返回 0。
        // 此时必须复核 owner，而不能把正常推进中的 Clean 误判为 ownership 丢失。
        Integer ownerCount = jdbcTemplate.queryForObject(
                "select count(*) from DT_TRANSFER_BATCH where ID=:id and STATUS=:ownerStatus "
                        + "and WORKER_ID=:workerId and CLAIM_TIME=:claimTime",
                params, Integer.class);
        return Objects.nonNull(ownerCount) && ownerCount.intValue() > 0;
    }

    /**
     * 将已超时 RUNNING 批次标记为 FAILED。
     *
     * @param batchId 批次 ID
     * @param workerId 原执行节点标识
     * @param claimTime 原领取时间
     * @param runningTimeoutBefore RUNNING 超时边界
     * @return 是否标记成功
     */
    public boolean markTimedOutRunningBatchFailed(Long batchId, String workerId, Timestamp claimTime,
            Timestamp runningTimeoutBefore) {
        // 超时回收负责结束失联执行态，不能用重试上限阻止 FAILED 落账。
        // 同时绑定原 owner，禁止旧等待线程把已经由其他节点重新领取的新 RUNNING owner 标记失败。
        String sql = "update DT_TRANSFER_BATCH set STATUS='FAILED',FAIL_STAGE='STATUS_UPDATE',FAIL_REASON=:failReason,RETRY_COUNT=COALESCE(RETRY_COUNT,0),UPDATE_TIME=:updateTime where ID=:id and STATUS='RUNNING' and WORKER_ID=:workerId and CLAIM_TIME=:claimTime and CLAIM_TIME<:runningTimeoutBefore";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("runningTimeoutBefore", runningTimeoutBefore);
        params.addValue("failReason", "RUNNING批次超时，workerId=" + workerId + "，claimTime=" + claimTime);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 查询超时 CLEANING 批次。
     *
     * @param cleaningTimeoutBefore CLEANING 超时边界
     * @param limit 最大候选数量
     * @return 超时 CLEANING 批次候选
     */
    public List<BatchControl> listTimedOutCleaningBatches(Timestamp cleaningTimeoutBefore, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME "
                            + "from DT_TRANSFER_BATCH where STATUS='CLEANING' "
                            + "and (UPDATE_TIME is null or UPDATE_TIME<?) order by UPDATE_TIME,BATCH_NO");
            // CLEANING 恢复只扫描少量超时批次，避免每轮调度扫全量控制账本。
            statement.setMaxRows(maxRows);
            // 即使已达到重试上限，失联 CLEANING 也必须转为最终 FAILED 后才能完成任务汇总。
            statement.setObject(1, cleaningTimeoutBefore);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<BatchControl> batches = new java.util.ArrayList<BatchControl>();
            BeanPropertyRowMapper<BatchControl> mapper = new BeanPropertyRowMapper<BatchControl>(BatchControl.class);
            int rowNum = 0;
            while (resultSet.next()) {
                batches.add(mapper.mapRow(resultSet, rowNum++));
            }
            return batches;
        });
    }

    /**
     * 将已超时 CLEANING 批次标记为 FAILED/CLEAN。
     *
     * @param batchId 批次 ID
     * @param cleaningTimeoutBefore CLEANING 超时边界
     * @return 是否标记成功
     */
    public boolean markTimedOutCleaningBatchFailed(Long batchId, Timestamp cleaningTimeoutBefore) {
        // CLEANING 先收敛为 FAILED，是否重新领取由后续重试条件单独决定。
        String sql = "update DT_TRANSFER_BATCH set STATUS='FAILED',FAIL_STAGE='CLEAN',FAIL_REASON=:failReason,RETRY_COUNT=COALESCE(RETRY_COUNT,0),UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS='CLEANING' and (UPDATE_TIME is null or UPDATE_TIME<:cleaningTimeoutBefore)";
        MapSqlParameterSource params = new MapSqlParameterSource("id", batchId);
        params.addValue("cleaningTimeoutBefore", cleaningTimeoutBefore);
        params.addValue("failReason", "CLEANING批次超时，超时边界=" + cleaningTimeoutBefore);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 查询可执行 Clean 的批次候选。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行 Clean 的批次候选
     */
    public List<BatchControl> listCleanableBatches(int maxRetryCount, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME "
                            + "from DT_TRANSFER_BATCH where STATUS in ('VERIFY_DONE','CLEANING') "
                            + "or (STATUS='FAILED' and FAIL_STAGE='CLEAN' and COALESCE(RETRY_COUNT,0)<?) order by BATCH_NO");
            // Clean 调度按候选批次分批扫描，避免一次读取全量历史批次。
            statement.setMaxRows(maxRows);
            statement.setObject(1, maxRetryCount);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<BatchControl> batches = new java.util.ArrayList<BatchControl>();
            BeanPropertyRowMapper<BatchControl> mapper = new BeanPropertyRowMapper<BatchControl>(BatchControl.class);
            int rowNum = 0;
            while (resultSet.next()) {
                batches.add(mapper.mapRow(resultSet, rowNum++));
            }
            return batches;
        });
    }

    /**
     * 查询存在可执行 Clean 批次的任务 ID。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选任务数量
     * @return 可执行 Clean 的任务 ID 列表
     */
    public List<Long> listCleanableTaskIds(int maxRetryCount, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select distinct TASK_ID from DT_TRANSFER_BATCH where STATUS in ('VERIFY_DONE','CLEANING') "
                            + "or (STATUS='FAILED' and FAIL_STAGE='CLEAN' and COALESCE(RETRY_COUNT,0)<?) order by TASK_ID");
            // 先按任务建立调度上下文，避免一轮固定批次分组阻塞同任务的动态补位。
            statement.setMaxRows(maxRows);
            statement.setObject(1, maxRetryCount);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<Long> taskIds = new java.util.ArrayList<Long>();
            while (resultSet.next()) {
                taskIds.add(resultSet.getLong(1));
            }
            return taskIds;
        });
    }

    /**
     * 按任务查询可执行 Clean 的批次候选。
     *
     * @param taskId 任务 ID
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选批次数量
     * @return 指定任务的可执行 Clean 批次候选
     */
    public List<BatchControl> listCleanableBatches(Long taskId, int maxRetryCount, int limit) {
        int maxRows = Math.max(limit, 1);
        PreparedStatementCreator statementCreator = connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "select ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,FAIL_STAGE,FAIL_REASON,START_TIME,END_TIME,CREATE_TIME,UPDATE_TIME "
                            + "from DT_TRANSFER_BATCH where TASK_ID=? and (STATUS in ('VERIFY_DONE','CLEANING') "
                            + "or (STATUS='FAILED' and FAIL_STAGE='CLEAN' and COALESCE(RETRY_COUNT,0)<?)) order by BATCH_NO");
            // 每个任务只保留有限数量的 CLEANING 批次，避免千万级任务一次进入内存。
            statement.setMaxRows(maxRows);
            statement.setObject(1, taskId);
            statement.setObject(2, maxRetryCount);
            return statement;
        };
        return jdbcTemplate.getJdbcTemplate().query(statementCreator, resultSet -> {
            java.util.ArrayList<BatchControl> batches = new java.util.ArrayList<BatchControl>();
            BeanPropertyRowMapper<BatchControl> mapper = new BeanPropertyRowMapper<BatchControl>(BatchControl.class);
            int rowNum = 0;
            while (resultSet.next()) {
                batches.add(mapper.mapRow(resultSet, rowNum++));
            }
            return batches;
        });
    }

    /**
     * 领取批次进入 Clean 阶段。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param maxRetryCount 最大重试次数
     * @return 是否领取成功
     */
    public boolean claimBatchForClean(Long batchId, String workerId, Timestamp claimTime, int maxRetryCount) {
        String sql = "update DT_TRANSFER_BATCH set STATUS='CLEANING',WORKER_ID=:workerId,CLAIM_TIME=:claimTime,FAIL_STAGE=null,FAIL_REASON=null,"
                + "RETRY_COUNT=case when STATUS='FAILED' then COALESCE(RETRY_COUNT,0)+1 else COALESCE(RETRY_COUNT,0) end,UPDATE_TIME=:updateTime "
                + "where ID=:id and (STATUS='VERIFY_DONE' or (STATUS='FAILED' and FAIL_STAGE='CLEAN' and COALESCE(RETRY_COUNT,0)<:maxRetryCount))";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("maxRetryCount", maxRetryCount);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }

    /**
     * 按原 owner CAS 接管已完成 Inline 的 CLEANING 批次。
     *
     * @param batchId 批次 ID
     * @param currentWorkerId 当前 owner
     * @param currentClaimTime 当前领取时间
     * @param workerId 新 Clean owner
     * @param claimTime 新领取时间
     * @return 是否接管成功
     */
    public boolean claimCleaningBatchForHandoff(Long batchId, String currentWorkerId,
            Timestamp currentClaimTime, String workerId, Timestamp claimTime) {
        String sql = "update DT_TRANSFER_BATCH set WORKER_ID=:workerId,CLAIM_TIME=:claimTime,UPDATE_TIME=:updateTime "
                + "where ID=:id and STATUS='CLEANING' and WORKER_ID=:currentWorkerId and CLAIM_TIME=:currentClaimTime";
        MapSqlParameterSource params = createClaimParams(batchId, workerId, claimTime);
        params.addValue("currentWorkerId", currentWorkerId);
        params.addValue("currentClaimTime", currentClaimTime);
        params.addValue("updateTime", new Timestamp(System.currentTimeMillis()));
        return jdbcTemplate.update(sql, params) > 0;
    }
    private MapSqlParameterSource createClaimParams(Long batchId, String workerId, Timestamp claimTime) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("id", batchId);
        params.addValue("workerId", workerId);
        params.addValue("claimTime", claimTime);
        return params;
    }
}
