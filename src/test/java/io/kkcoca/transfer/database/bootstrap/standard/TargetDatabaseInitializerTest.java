package io.kkcoca.transfer.database.bootstrap.standard;

import io.kkcoca.transfer.database.DatabaseVersionStatus;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.core.io.Resource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 目标库初始化模板单元测试。
 *
 * @author by AI.Coding
 * @date 2026-08-27
 */
public class TargetDatabaseInitializerTest {

    /** 默认版本检查应表示宿主管理的目标库已就绪。 */
    @Test
    public void checkVersionShouldReturnReadyByDefault() {
        DatabaseVersionStatus status = new TargetDatabaseInitializer().checkVersion();

        Assert.assertTrue(status.isTargetPrepared());
        Assert.assertFalse(status.hasConflict());
    }

    /** 默认初始化入口应为空操作。 */
    @Test
    public void initializeShouldDoNothingByDefault() throws Exception {
        new TargetDatabaseInitializer().initialize();
    }

    /** 默认升级入口应明确拒绝不受支持的升级。 */
    @Test(expected = UnsupportedOperationException.class)
    public void upgradeShouldBeUnsupportedByDefault() throws Exception {
        new TargetDatabaseInitializer().upgrade();
    }

    /** 升级步骤应按输入顺序交给单步执行入口。 */
    @Test
    public void executeUpgradeStepsShouldPreserveOrder() throws Exception {
        RecordingInitializer initializer = new RecordingInitializer();
        TargetDatabaseInitializer.UpgradeStep first =
                new TargetDatabaseInitializer.UpgradeStep("81", "u80sp2to81");
        TargetDatabaseInitializer.UpgradeStep second =
                new TargetDatabaseInitializer.UpgradeStep("82", "u81sp2to82");

        initializer.execute(Arrays.asList(first, second));

        Assert.assertEquals(Arrays.asList("81", "82"), initializer.executedVersions);
        Assert.assertEquals("u80sp2to81", first.getScriptNamespace());
    }

    /** 空升级步骤列表应直接返回。 */
    @Test
    public void executeUpgradeStepsShouldIgnoreEmptyList() throws Exception {
        RecordingInitializer initializer = new RecordingInitializer();

        initializer.execute(Collections.<TargetDatabaseInitializer.UpgradeStep>emptyList());

        Assert.assertTrue(initializer.executedVersions.isEmpty());
    }

    /** 国产数据库应解析到对应的目标库初始化脚本。 */
    @Test
    public void resolveTargetInitScriptShouldUseDialectPath() {
        RecordingInitializer initializer = new RecordingInitializer();

        assertInitScript(initializer, DatabaseType.DM, "sql/init/DM.sql");
        assertInitScript(initializer, DatabaseType.KINGBASE, "sql/init/KINGBASE.sql");
        assertInitScript(initializer, DatabaseType.VASTBASE, "sql/init/POSTGRESQL.sql");
        assertInitScript(initializer, DatabaseType.OSCAR, "sql/init/OSCAR.sql");
        assertInitScript(initializer, DatabaseType.GBASE, "sql/init/GBASE.sql");
    }

    /** 校验指定方言的初始化脚本路径及资源存在性。 */
    private void assertInitScript(RecordingInitializer initializer, DatabaseType type, String expectedPath) {
        DatabaseDialect dialect = DatabaseDialects.get(type);
        Assert.assertEquals(expectedPath, dialect.getTargetInitScriptPath());
        Assert.assertNotNull(initializer.resolveInitScript(dialect));
    }

    /** 记录升级顺序的测试初始化器。 */
    private static final class RecordingInitializer extends TargetDatabaseInitializer {

        private final List<String> executedVersions = new ArrayList<String>();

        /** 暴露受保护的批量执行入口供测试调用。 */
        private void execute(List<UpgradeStep> steps) throws Exception {
            executeUpgradeSteps(steps);
        }

        /** 暴露受保护的初始化脚本解析入口供平台测试调用。 */
        private Resource resolveInitScript(DatabaseDialect dialect) {
            return resolveTargetInitScript(dialect);
        }

        /** 记录单步执行，不访问真实数据库。 */
        @Override
        protected void executeUpgradeStep(UpgradeStep step) {
            executedVersions.add(step.getTargetVersion());
        }
    }
}
