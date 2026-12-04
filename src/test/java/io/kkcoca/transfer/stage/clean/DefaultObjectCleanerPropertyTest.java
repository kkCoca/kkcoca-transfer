package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 默认对象清理器按TransferObject策略选择清理条件测试。 */
public class DefaultObjectCleanerPropertyTest {

    private DataSource dataSource;
    private JdbcTemplate jdbcTemplate;
    private DefaultObjectCleaner cleaner;

    /** 创建独立SQLite数据库和属性清理器。 */
    @Before
    public void setUp() {
        dataSource = new DriverManagerDataSource("jdbc:sqlite:target/" + UUID.randomUUID() + ".db");
        jdbcTemplate = new JdbcTemplate(dataSource);
        List<TransferObjectDefinition<?>> definitions = new ArrayList<TransferObjectDefinition<?>>(CleanerTestDefinitions.all());
        cleaner = new DefaultObjectCleaner(dataSource, definitions, 500, 0);
    }

    /** CtpAffair应按OBJECT_ID删除并返回实际删除行数。 */
    @Test
    public void ctpAffairShouldCleanByObjectId() {
        jdbcTemplate.execute("create table CTP_AFFAIR(ID bigint primary key,OBJECT_ID bigint)");
        jdbcTemplate.update("insert into CTP_AFFAIR(ID,OBJECT_ID) values(1,100),(2,100),(3,200)");
        ItemControl item = createItem("CtpAffair", "CTP_AFFAIR", "OBJECT_ID", "100,200", "1,2,3");

        ObjectCleanResult result = cleaner.clean(ObjectCleanRequest.fromItem(item, 1));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(2, result.getCleanCount());
        Assert.assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject(
                "select count(*) from CTP_AFFAIR", Integer.class));
    }

    /** WfWorkitemHistory应按CASEID删除。 */
    @Test
    public void workitemHistoryShouldCleanByCaseId() {
        jdbcTemplate.execute("create table WF_WORKITEM_HISTORY(ID bigint primary key,CASEID bigint)");
        jdbcTemplate.update("insert into WF_WORKITEM_HISTORY(ID,CASEID) values(1,300),(2,300),(3,400)");
        ItemControl item = createItem("WfWorkitemHistory", "WF_WORKITEM_HISTORY", "CASEID", "300", "1,2");

        ObjectCleanResult result = cleaner.clean(ObjectCleanRequest.fromItem(item, 1));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(2, result.getCleanCount());
    }

    /** 未启用过滤列Clean的对象应继续按ID删除。 */
    @Test
    public void idCleanObjectShouldKeepIdClean() {
        jdbcTemplate.execute("create table COL_SUMMARY(ID bigint primary key)");
        jdbcTemplate.update("insert into COL_SUMMARY(ID) values(1),(2)");
        ItemControl item = createItem("ColSummary", "COL_SUMMARY", null, null, "1,2");

        ObjectCleanResult result = cleaner.clean(ObjectCleanRequest.fromItem(item, 1));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(1, result.getCleanCount());
    }

    /** 创建测试Item。 */
    private ItemControl createItem(String objectType, String tableName, String filterColumn,
            String filterValues, String objectIds) {
        ItemControl item = new ItemControl();
        item.setId(1L);
        item.setBatchId(2L);
        item.setObjectType(objectType);
        item.setTableName(tableName);
        item.setObjectIds(objectIds);
        item.setFilterColumn(filterColumn);
        item.setFilterValues(filterValues);
        item.setReadCount(objectIds.split(",").length);
        return item;
    }
}
