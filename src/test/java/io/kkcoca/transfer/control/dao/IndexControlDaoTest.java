package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.control.enums.IndexControlStatus;
import io.kkcoca.transfer.util.IdService;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.Arrays;
import java.util.List;

/**
 * 索引控制账本 DAO 测试。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public class IndexControlDaoTest {

    /** 索引控制账本 DAO。 */
    private IndexControlDao dao;

    /**
     * 初始化 SQLite 控制表。
     */
    @Before
    public void setUp() {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("CREATE TABLE DT_TRANSFER_INDEX_CONTROL ("
                + "ID integer primary key, STATUS varchar(32) NOT NULL, INDEX_COUNT integer NOT NULL, "
                + "DROPPED_COUNT integer NOT NULL, RESTORED_COUNT integer NOT NULL, INDEX_DEFINITION_JSON text NOT NULL, "
                + "FAIL_REASON text, CREATE_TIME timestamp NOT NULL, UPDATE_TIME timestamp NOT NULL)");
        IdService idService = new IdService();
        idService.setWorkerNo(1L);
        dao = new IndexControlDao();
        dao.setJdbcTemplate(jdbcTemplate);
        dao.setIdService(idService);
    }

    /**
     * 创建控制记录后应能查询待恢复记录并还原 JSON 索引定义。
     */
    @Test
    public void createAndFindPendingRestoreControl() {
        List<IndexControl.IndexDefinition> indexes = Arrays.asList(new IndexControl.IndexDefinition("ORDER_TASK",
                "IDX_AFFAIR_MEMBER", false, Arrays.asList("MEMBER_ID", "CREATE_DATE")));

        IndexControl control = dao.createControl(indexes);
        dao.updateState(control.getId(), IndexControlStatus.DROPPED, 1, 0, null);

        List<IndexControl> pending = dao.findPendingRestoreControls();
        Assert.assertEquals(1, pending.size());
        Assert.assertEquals(IndexControlStatus.DROPPED, pending.get(0).getStatus());
        Assert.assertEquals("IDX_AFFAIR_MEMBER", pending.get(0).getIndexes().get(0).getIndexName());
        Assert.assertEquals(Arrays.asList("MEMBER_ID", "CREATE_DATE"), pending.get(0).getIndexes().get(0).getColumns());
    }

    /**
     * PREPARED 控制记录可能来自删除过程中宕机，必须进入待恢复列表。
     */
    @Test
    public void preparedControlShouldBePendingRestore() {
        dao.createControl(Arrays.asList(new IndexControl.IndexDefinition("ORDER_TASK",
                "IDX_AFFAIR_MEMBER", false, Arrays.asList("MEMBER_ID"))));

        List<IndexControl> pending = dao.findPendingRestoreControls();
        Assert.assertEquals(1, pending.size());
        Assert.assertEquals(IndexControlStatus.PREPARED, pending.get(0).getStatus());
    }

    /**
     * prepare 失败但已补偿恢复的 FAILED 控制记录不应进入待恢复列表。
     */
    @Test
    public void failedControlShouldNotBePendingRestore() {
        IndexControl control = dao.createControl(Arrays.asList(new IndexControl.IndexDefinition("ORDER_TASK",
                "IDX_AFFAIR_MEMBER", false, Arrays.asList("MEMBER_ID"))));
        dao.updateState(control.getId(), IndexControlStatus.FAILED, 1, 1, "drop failed");

        Assert.assertTrue(dao.findPendingRestoreControls().isEmpty());
    }
}