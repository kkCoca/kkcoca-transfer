package io.kkcoca.transfer.control.dao;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.control.enums.IndexControlStatus;
import io.kkcoca.transfer.control.exception.ControlException;
import io.kkcoca.transfer.util.IdService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * 索引控制账本 DAO，负责持久化目标库索引删除与恢复状态。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public class IndexControlDao {

    /** 控制账本 JdbcTemplate。 */
    private JdbcTemplate jdbcTemplate;
    /** 控制记录 ID 服务。 */
    private IdService idService;
    /** JSON 序列化器。 */
    private ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 设置控制账本 JdbcTemplate。
     *
     * @param jdbcTemplate 控制账本 JdbcTemplate
     */
    public void setJdbcTemplate(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 设置 ID 服务。
     *
     * @param idService ID 服务
     */
    public void setIdService(IdService idService) {
        this.idService = idService;
    }

    /**
     * 设置 JSON 序列化器。
     *
     * @param objectMapper JSON 序列化器
     */
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 创建索引控制记录。
     *
     * @param indexes 索引定义
     * @return 已持久化控制记录
     */
    public IndexControl createControl(List<IndexControl.IndexDefinition> indexes) {
        Long id = idService.nextId();
        Date now = new Date();
        String indexDefinitionJson = toJson(indexes);
        int count = indexes.size();
        jdbcTemplate.update("INSERT INTO DT_TRANSFER_INDEX_CONTROL "
                        + "(ID, STATUS, INDEX_COUNT, DROPPED_COUNT, RESTORED_COUNT, "
                        + "INDEX_DEFINITION_JSON, FAIL_REASON, CREATE_TIME, UPDATE_TIME) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, IndexControlStatus.PREPARED.name(), count, 0, 0, indexDefinitionJson, null,
                new Timestamp(now.getTime()), new Timestamp(now.getTime()));

        IndexControl control = new IndexControl();
        control.setId(id);
        control.setStatus(IndexControlStatus.PREPARED);
        control.setIndexCount(count);
        control.setDroppedCount(0);
        control.setRestoredCount(0);
        control.setCreateTime(now);
        control.setUpdateTime(now);
        control.setIndexes(indexes);
        return control;
    }

    /**
     * 更新索引控制状态和执行计数。
     *
     * @param controlId 控制记录 ID
     * @param status 控制状态
     * @param droppedCount 删除成功数量
     * @param restoredCount 恢复成功数量
     * @param failReason 失败原因
     */
    public void updateState(Long controlId, IndexControlStatus status, int droppedCount, int restoredCount, String failReason) {
        jdbcTemplate.update("UPDATE DT_TRANSFER_INDEX_CONTROL "
                        + "SET STATUS = ?, DROPPED_COUNT = ?, RESTORED_COUNT = ?, FAIL_REASON = ?, UPDATE_TIME = ? "
                        + "WHERE ID = ?",
                status.name(), droppedCount, restoredCount, failReason, new Timestamp(System.currentTimeMillis()), controlId);
    }

    /**
     * 查询待恢复索引控制记录。
     *
     * @return 待恢复控制记录列表
     */
    public List<IndexControl> findPendingRestoreControls() {
        List<String> statuses = Arrays.asList(IndexControlStatus.PREPARED.name(),
                IndexControlStatus.DROPPED.name(), IndexControlStatus.RESTORE_FAILED.name());
        String sql = "SELECT ID, STATUS, INDEX_COUNT, DROPPED_COUNT, RESTORED_COUNT, "
                + "INDEX_DEFINITION_JSON, FAIL_REASON, CREATE_TIME, UPDATE_TIME "
                + "FROM DT_TRANSFER_INDEX_CONTROL "
                + "WHERE STATUS IN (?, ?, ?) ORDER BY CREATE_TIME ASC";
        return jdbcTemplate.query(sql, new IndexControlRowMapper(), statuses.get(0), statuses.get(1), statuses.get(2));
    }

    /**
     * 将索引定义转换为 JSON。
     *
     * @param indexes 索引定义
     * @return JSON 文本
     */
    private String toJson(List<IndexControl.IndexDefinition> indexes) {
        try {
            return objectMapper.writeValueAsString(indexes);
        } catch (Exception e) {
            throw new ControlException("序列化目标库索引控制定义失败", e);
        }
    }

    /**
     * 从 JSON 读取索引定义。
     *
     * @param indexDefinitionJson JSON 文本
     * @return 索引定义
     */
    private List<IndexControl.IndexDefinition> fromJson(String indexDefinitionJson) {
        try {
            return objectMapper.readValue(indexDefinitionJson, new TypeReference<List<IndexControl.IndexDefinition>>() {
            });
        } catch (Exception e) {
            throw new ControlException("反序列化目标库索引控制定义失败", e);
        }
    }

    /**
     * 索引控制记录行映射器。
     *
     * @author by AI.Coding
     * @date 2026-07-08
     */
    private class IndexControlRowMapper implements RowMapper<IndexControl> {
        /**
         * 映射单行索引控制记录。
         *
         * @param rs 结果集
         * @param rowNum 行号
         * @return 索引控制记录
         * @throws SQLException 读取结果集失败时抛出
         */
        @Override
        public IndexControl mapRow(ResultSet rs, int rowNum) throws SQLException {
            IndexControl control = new IndexControl();
            // GBase JDBC 在 Oracle 模式下按列名读取投影结果不稳定，按固定 SELECT 顺序读取。
            control.setId(rs.getLong(1));
            control.setStatus(IndexControlStatus.valueOf(rs.getString(2)));
            control.setIndexCount(rs.getInt(3));
            control.setDroppedCount(rs.getInt(4));
            control.setRestoredCount(rs.getInt(5));
            control.setFailReason(rs.getString(7));
            Timestamp createTime = rs.getTimestamp(8);
            Timestamp updateTime = rs.getTimestamp(9);
            control.setCreateTime(Objects.isNull(createTime) ? null : new Date(createTime.getTime()));
            control.setUpdateTime(Objects.isNull(updateTime) ? null : new Date(updateTime.getTime()));
            control.setIndexes(fromJson(rs.getString(6)));
            return control;
        }
    }
}