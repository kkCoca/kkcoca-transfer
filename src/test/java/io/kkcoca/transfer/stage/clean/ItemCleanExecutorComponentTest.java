package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.service.ControlServiceImpl;
import io.kkcoca.transfer.stage.clean.transaction.CleanTransactionExecutor;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Arrays;
import java.util.List;

/**
 * Item 分段清理真实事务测试，验证业务删除和控制账本检查点的原子性。
 *
 * @author by AI.Coding
 * @date 2026-07-12
 */
public class ItemCleanExecutorComponentTest {

    /** SQLite 测试连接。 */
    private Connection connection;
    /** 单连接数据源。 */
    private SingleConnectionDataSource dataSource;
    /** JDBC 模板。 */
    private JdbcTemplate jdbcTemplate;
    /** 控制账本服务。 */
    private ControlServiceImpl controlService;

    /**
     * 初始化业务表、最小控制表和六条待清理数据。
     */
    @Before
    public void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        dataSource = new SingleConnectionDataSource(connection, true);
        jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("create table ORDER_HEADER(ID integer primary key)");
        jdbcTemplate.execute("create table DT_TRANSFER_ITEM("
                + "ID integer primary key,CLEAN_COUNT integer,CLEAN_OFFSET integer,"
                + "CLEAN_STATUS varchar(32),FAIL_REASON text,RETRY_COUNT integer,UPDATE_TIME timestamp)");
        for (int id = 1; id <= 6; id++) {
            jdbcTemplate.update("insert into ORDER_HEADER(ID) values(?)", id);
        }
        jdbcTemplate.execute("insert into DT_TRANSFER_ITEM"
                + "(ID,CLEAN_COUNT,CLEAN_OFFSET,CLEAN_STATUS,RETRY_COUNT,UPDATE_TIME)"
                + " values(100,0,0,'NOT_CLEANED',0,CURRENT_TIMESTAMP)");

        ItemControlDao itemControlDao = new ItemControlDao();
        itemControlDao.setDataSource(dataSource);
        controlService = new ControlServiceImpl();
        controlService.setItemControlDao(itemControlDao);
    }

    /**
     * 关闭SQLite测试连接。
     */
    @After
    public void tearDown() throws Exception {
        dataSource.destroy();
        connection.close();
    }

    /**
     * 第二段失败应回滚该段删除，重试时从第一段已提交offset继续。
     */
    @Test
    public void failedChunkShouldRollbackAndResumeFromCommittedOffset() {
        ItemControl item = createItem();
        CleanTransactionExecutor transactionExecutor =
                new CleanTransactionExecutor(new DataSourceTransactionManager(dataSource));
        ItemCleanExecutor firstExecutor = new ItemCleanExecutor(controlService,
                new DeletingCleaner(jdbcTemplate, 2), transactionExecutor, 2);

        ObjectCleanResult firstResult = firstExecutor.clean(item);

        Assert.assertTrue(firstResult.hasFailure());
        Assert.assertEquals(4, countBusinessRows());
        assertLedger(2, 2, ItemCleanStatus.FAILED);

        ItemCleanExecutor retryExecutor = new ItemCleanExecutor(controlService,
                new DeletingCleaner(jdbcTemplate, 0), transactionExecutor, 2);
        ObjectCleanResult retryResult = retryExecutor.clean(item);

        Assert.assertFalse(retryResult.hasFailure());
        Assert.assertEquals(0, countBusinessRows());
        assertLedger(6, 6, ItemCleanStatus.CLEANED);
    }

    /**
     * 创建带六个对象 ID 的测试 item。
     */
    private ItemControl createItem() {
        ItemControl item = new ItemControl();
        item.setId(100L);
        item.setBatchId(200L);
        item.setObjectType("OrderHeader");
        item.setTableName("ORDER_HEADER");
        item.setObjectIds(new RootIdsCodec().encode(Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L)));
        item.setCleanCount(0);
        item.setCleanOffset(0);
        item.setCleanStatus(ItemCleanStatus.NOT_CLEANED.name());
        return item;
    }

    /**
     * 统计剩余业务数据。
     */
    private int countBusinessRows() {
        return jdbcTemplate.queryForObject("select count(*) from ORDER_HEADER", Integer.class);
    }

    /**
     * 校验数据库中的清理检查点。
     */
    private void assertLedger(int cleanOffset, int cleanCount, ItemCleanStatus status) {
        List<Integer> values = jdbcTemplate.queryForObject(
                "select CLEAN_OFFSET,CLEAN_COUNT from DT_TRANSFER_ITEM where ID=100",
                (resultSet, rowNum) -> Arrays.asList(resultSet.getInt(1), resultSet.getInt(2)));
        String cleanStatus = jdbcTemplate.queryForObject(
                "select CLEAN_STATUS from DT_TRANSFER_ITEM where ID=100", String.class);
        Assert.assertEquals(Integer.valueOf(cleanOffset), values.get(0));
        Assert.assertEquals(Integer.valueOf(cleanCount), values.get(1));
        Assert.assertEquals(status.name(), cleanStatus);
    }

    /**
     * 在当前Spring事务连接中执行删除，并可在指定调用后返回失败。
     *
     * @author by AI.Coding
     * @date 2026-07-12
     */
    private static class DeletingCleaner implements ObjectCleaner {
        /** JDBC模板。 */
        private final JdbcTemplate jdbcTemplate;
        /** 指定失败调用序号，零表示不失败。 */
        private final int failureCall;
        /** 当前调用次数。 */
        private int callCount;

        /** 创建删除型清理器。 */
        private DeletingCleaner(JdbcTemplate jdbcTemplate, int failureCall) {
            this.jdbcTemplate = jdbcTemplate;
            this.failureCall = failureCall;
        }

        /** {@inheritDoc} */
        @Override
        public ObjectCleanResult clean(ObjectCleanRequest request) {
            callCount++;
            ItemControl item = request.getItem();
            List<Long> allIds = new RootIdsCodec().decode(item.getObjectIds());
            int offset = item.getCleanOffset();
            int nextOffset = Math.min(offset + request.getTransactionSize(), allIds.size());
            List<Long> ids = allIds.subList(offset, nextOffset);
            request.setObjectIds(new RootIdsCodec().encode(ids));
            int cleanCount = 0;
            for (Long id : ids) {
                cleanCount += jdbcTemplate.update("delete from ORDER_HEADER where ID=?", id);
            }
            if (callCount == failureCall) {
                // 删除后返回失败用于验证事务执行器确实回滚当前分段。
                return ObjectCleanResult.failed("模拟分段事务失败");
            }
            item.setCleanOffset(nextOffset);
            item.setCleanCount(item.getCleanCount() + cleanCount);
            item.setCleanStatus(nextOffset == allIds.size()
                    ? ItemCleanStatus.CLEANED.name() : ItemCleanStatus.NOT_CLEANED.name());
            return ObjectCleanResult.cleaned(cleanCount);
        }
    }
}
