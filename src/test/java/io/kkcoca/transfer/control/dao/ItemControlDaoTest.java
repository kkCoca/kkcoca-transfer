package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.ItemControl;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

/**
 * 数据转储对象明细控制 DAO 测试。
 *
 * @author by AI.Coding
 * @date 2026-07-16
 */
public class ItemControlDaoTest {

    /** 新增和查询 Item 时应完整保留同步过滤范围。 */
    @Test
    public void saveShouldPersistFilterRange() throws Exception {
        DataSource dataSource = new DriverManagerDataSource(
                "jdbc:sqlite:target/" + UUID.randomUUID().toString() + ".db");
        ItemControlDao dao = new ItemControlDao();
        dao.setDataSource(dataSource);
        createTables(dataSource);
        ItemControl item = createItem();

        dao.save(item);
        List<ItemControl> items = dao.listByBatchId(item.getBatchId());

        Assert.assertEquals(1, items.size());
        Assert.assertEquals("OBJECT_ID", items.get(0).getFilterColumn());
        Assert.assertEquals("101,102", items.get(0).getFilterValues());
    }

    /** 当前 Clean owner 可以更新 Item，旧 owner 不得覆盖结果或递增重试次数。 */
    @Test
    public void updateCleanResultByOwnerShouldFenceStaleWorker() throws Exception {
        DataSource dataSource = new DriverManagerDataSource(
                "jdbc:sqlite:target/" + UUID.randomUUID().toString() + ".db");
        ItemControlDao dao = new ItemControlDao();
        dao.setDataSource(dataSource);
        createTables(dataSource);
        Timestamp claimTime = new Timestamp(1234000L);
        insertCleaningBatch(dataSource, claimTime);
        insertItem(dataSource);

        boolean currentOwnerUpdated = dao.updateCleanResultByOwner(
                10L, 20L, "clean-worker", claimTime, "CLEANING", 7, "FAILED", "当前 owner 失败");
        boolean staleOwnerUpdated = dao.updateCleanResultByOwner(
                10L, 20L, "stale-worker", claimTime, "CLEANING", 99, "FAILED", "旧 owner 覆盖");
        List<ItemControl> items = dao.listByBatchId(20L);

        Assert.assertTrue(currentOwnerUpdated);
        Assert.assertFalse(staleOwnerUpdated);
        Assert.assertEquals(1, items.size());
        Assert.assertEquals(Integer.valueOf(7), items.get(0).getCleanCount());
        Assert.assertEquals("FAILED", items.get(0).getCleanStatus());
        Assert.assertEquals("当前 owner 失败", items.get(0).getFailReason());
        Assert.assertEquals(Integer.valueOf(1), items.get(0).getRetryCount());
    }

    /** 创建 owner 条件更新所需的最小控制表。 */
    private void createTables(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table DT_TRANSFER_BATCH("
                    + "ID integer primary key,STATUS varchar(32),WORKER_ID varchar(64),CLAIM_TIME timestamp)");
            statement.execute("create table DT_TRANSFER_ITEM("
                    + "ID integer primary key,TASK_ID integer,BATCH_ID integer,OBJECT_TYPE varchar(64),"
                    + "TABLE_NAME varchar(64),OBJECT_IDS varchar(255),FILTER_PROPERTY varchar(64),"
                    + "FILTER_VALUES varchar(255),READ_COUNT integer,WRITE_COUNT integer,"
                    + "SYNC_STATUS varchar(32),VERIFY_STATUS varchar(32),VERIFY_MESSAGE varchar(255),"
                    + "CLEAN_STATUS varchar(32),CLEAN_COUNT integer,CLEAN_OFFSET integer,FAIL_REASON varchar(255),"
                    + "RETRY_COUNT integer,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
        }
    }

    /** 插入当前 CLEANING owner。 */
    private void insertCleaningBatch(DataSource dataSource, Timestamp claimTime) throws Exception {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "insert into DT_TRANSFER_BATCH(ID,STATUS,WORKER_ID,CLAIM_TIME) values(?,?,?,?)")) {
            statement.setLong(1, 20L);
            statement.setString(2, "CLEANING");
            statement.setString(3, "clean-worker");
            statement.setTimestamp(4, claimTime);
            statement.executeUpdate();
        }
    }

    /** 插入初始待清理 Item。 */
    private void insertItem(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("insert into DT_TRANSFER_ITEM("
                    + "ID,TASK_ID,BATCH_ID,OBJECT_TYPE,TABLE_NAME,OBJECT_IDS,CLEAN_STATUS,CLEAN_COUNT,"
                    + "CLEAN_OFFSET,RETRY_COUNT,CREATE_TIME,UPDATE_TIME) values("
                    + "10,1,20,'OrderTask','ORDER_TASK','1','NOT_CLEANED',0,0,0,"
                    + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        }
    }

    /** 创建包含过滤范围的完整 Item。 */
    private ItemControl createItem() {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        ItemControl item = new ItemControl();
        item.setId(11L);
        item.setTaskId(1L);
        item.setBatchId(21L);
        item.setObjectType("OrderTask");
        item.setTableName("ORDER_TASK");
        item.setObjectIds("1,2,3");
        item.setFilterColumn("OBJECT_ID");
        item.setFilterValues("101,102");
        item.setReadCount(3);
        item.setWriteCount(3);
        item.setSyncStatus("SUCCESS");
        item.setVerifyStatus("NOT_VERIFIED");
        item.setCleanStatus("NOT_CLEANED");
        item.setCleanCount(0);
        item.setCleanOffset(0);
        item.setRetryCount(0);
        item.setCreateTime(now);
        item.setUpdateTime(now);
        return item;
    }
}
