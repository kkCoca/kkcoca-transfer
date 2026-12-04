package io.kkcoca.transfer.database.bootstrap.supplement.compare;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiffType;
import org.junit.Assert;
import org.junit.Test;

import java.sql.Types;
import java.util.List;

/**
 * 默认结构比较器单元测试，覆盖安全差异和阻断差异判定。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class DefaultSchemaComparatorTest {

    /**
     * 目标库缺少可为空字段时，应标记为可安全补齐。
     */
    @Test
    public void compareShouldMarkNullableMissingColumnSafe() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        sourceTable.addColumn(new LogicalColumn("EXT_FIELD", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                true, null, false, 2));
        source.addTable(sourceTable);
        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_HEADER");
        targetTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertEquals(SchemaDiffType.MISSING_COLUMN, diffs.get(0).getType());
        Assert.assertTrue(diffs.get(0).isSafe());
    }

    /**
     * 目标库缺少无默认值的非空字段时，应标记为阻断差异。
     */
    @Test
    public void compareShouldBlockNotNullMissingColumnWithoutDefault() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("MUST_INPUT", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                false, null, false, 1));
        source.addTable(sourceTable);
        LogicalSchema target = new LogicalSchema();
        target.addTable(new LogicalTable("ORDER_HEADER"));

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertTrue(diffs.get(0).isBlocking());
    }

    /**
     * 目标库存在源库没有的无默认值非空字段时，应阻断补齐成功。
     */
    @Test
    public void compareShouldBlockTargetExtraNotNullColumnWithoutDefault() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        source.addTable(sourceTable);
        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_HEADER");
        targetTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        targetTable.addColumn(new LogicalColumn("LOCAL_REQUIRED", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                false, null, false, 2));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertTrue(diffs.get(0).isBlocking());
        Assert.assertTrue(diffs.get(0).getUnsafeReason().contains("额外"));
    }

    /**
     * 目标库存在源库没有的额外唯一索引时，应阻断补齐成功。
     */
    @Test
    public void compareShouldBlockTargetExtraUniqueIndex() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("SUBJECT", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                true, null, false, 1));
        source.addTable(sourceTable);
        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_HEADER");
        targetTable.addColumn(new LogicalColumn("SUBJECT", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                true, null, false, 1));
        targetTable.addIndex(new LogicalIndex("UK_LOCAL_SUBJECT", true, java.util.Arrays.asList("SUBJECT"), false));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertTrue(diffs.get(0).isBlocking());
        Assert.assertTrue(diffs.get(0).getUnsafeReason().contains("额外唯一索引"));
    }

    /**
     * 目标库缺表时，应同时输出缺表和来源表索引差异。
     */
    @Test
    public void compareShouldEmitIndexesWhenTargetTableMissing() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("SUBJECT", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                true, null, false, 1));
        sourceTable.addIndex(new LogicalIndex("IDX_ORDER_HEADER_CODE", false,
                java.util.Arrays.asList("SUBJECT"), false));
        sourceTable.addIndex(new LogicalIndex("UK_ORDER_HEADER_CODE", true,
                java.util.Arrays.asList("SUBJECT"), false));
        source.addTable(sourceTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, new LogicalSchema());

        Assert.assertEquals(3, diffs.size());
        Assert.assertEquals(SchemaDiffType.MISSING_TABLE, diffs.get(0).getType());
        Assert.assertEquals(SchemaDiffType.MISSING_INDEX, diffs.get(1).getType());
        Assert.assertEquals(SchemaDiffType.MISSING_INDEX, diffs.get(2).getType());
    }

    /**
     * 目标表现有物理名称与源库不同时，补字段必须操作目标库真实表名。
     */
    @Test
    public void compareShouldUseTargetPhysicalNameForMissingColumn() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER", "ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        sourceTable.addColumn(new LogicalColumn("EXT_FIELD", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                true, null, false, 2));
        source.addTable(sourceTable);
        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_HEADER", "order_header");
        targetTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertEquals("order_header", diffs.get(0).getTableName());
    }

    /**
     * 目标表现有物理名称与源库不同时，补索引必须操作目标库真实表名。
     */
    @Test
    public void compareShouldUseTargetPhysicalNameForMissingIndex() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER", "ORDER_HEADER");
        sourceTable.addIndex(new LogicalIndex("IDX_ORDER_CODE", false,
                java.util.Arrays.asList("SUBJECT"), false));
        source.addTable(sourceTable);
        LogicalSchema target = new LogicalSchema();
        target.addTable(new LogicalTable("ORDER_HEADER", "order_header"));

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertEquals("order_header", diffs.get(0).getTableName());
    }

    /**
     * 目标库缺表时应使用业务逻辑名称建表，不能复制源库的小写物理名称。
     */
    @Test
    public void compareShouldUseLogicalNameWhenTargetTableMissing() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER", "order_header");
        sourceTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        source.addTable(sourceTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, new LogicalSchema());

        Assert.assertEquals(1, diffs.size());
        Assert.assertEquals(SchemaDiffType.MISSING_TABLE, diffs.get(0).getType());
        Assert.assertEquals("ORDER_HEADER", diffs.get(0).getTableName());
    }

    /**
     * 大对象文本的 JDBC COLUMN_SIZE 不是可比较的声明容量，不应误判为目标容量不足。
     */
    @Test
    public void compareShouldIgnoreReportedCapacityForClobTarget() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_CONTENT");
        sourceTable.addColumn(new LogicalColumn("CONTENT", Types.VARCHAR, "text",
                Integer.MAX_VALUE, Integer.MAX_VALUE, 0, true, null, false, 1));
        source.addTable(sourceTable);

        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_CONTENT");
        targetTable.addColumn(new LogicalColumn("CONTENT", Types.CLOB, "CLOB",
                4000, 4000, 0, true, null, false, 1));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertTrue(diffs.isEmpty());
    }

    /**
     * Oracle INTEGER通过JDBC表现为NUMBER(38,0)，SQL Server BIGINT仍可完整承载引擎Long值域。
     */
    @Test
    public void compareShouldAcceptOracleIntegerAsSqlServerBigintForLongDomain() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("ID", Types.NUMERIC, "NUMBER",
                38, 38, 0, false, null, true, 1));
        source.addTable(sourceTable);

        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_HEADER");
        targetTable.addColumn(new LogicalColumn("ID", Types.BIGINT, "bigint",
                19, 19, 0, false, null, true, 1));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertTrue(diffs.isEmpty());
    }

    /** Oracle INTEGER承载业务计数时，也应兼容SQL Server原生INTEGER。 */
    @Test
    public void compareShouldAcceptOracleIntegerAsSqlServerInteger() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_COMMENT");
        sourceTable.addColumn(new LogicalColumn("PRAISE_NUMBER", Types.NUMERIC, "NUMBER",
                38, 38, 0, true, null, false, 1));
        source.addTable(sourceTable);

        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_COMMENT");
        targetTable.addColumn(new LogicalColumn("PRAISE_NUMBER", Types.INTEGER, "int",
                10, 10, 0, true, null, false, 1));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertTrue(diffs.isEmpty());
    }

    /** 带小数位的Oracle NUMBER不是INTEGER语义，目标INTEGER仍必须阻断。 */
    @Test
    public void compareShouldBlockScaledOracleNumberToSqlServerInteger() {
        LogicalSchema source = new LogicalSchema();
        LogicalTable sourceTable = new LogicalTable("ORDER_HEADER");
        sourceTable.addColumn(new LogicalColumn("AMOUNT", Types.NUMERIC, "NUMBER",
                38, 38, 2, true, null, false, 1));
        source.addTable(sourceTable);

        LogicalSchema target = new LogicalSchema();
        LogicalTable targetTable = new LogicalTable("ORDER_HEADER");
        targetTable.addColumn(new LogicalColumn("AMOUNT", Types.INTEGER, "int",
                10, 10, 0, true, null, false, 1));
        target.addTable(targetTable);

        List<SchemaDiff> diffs = new DefaultSchemaComparator().compare(source, target);

        Assert.assertEquals(1, diffs.size());
        Assert.assertEquals(SchemaDiffType.COLUMN_CAPACITY_SMALLER, diffs.get(0).getType());
    }
}
