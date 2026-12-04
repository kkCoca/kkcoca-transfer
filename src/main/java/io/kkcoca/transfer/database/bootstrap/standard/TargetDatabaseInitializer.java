package io.kkcoca.transfer.database.bootstrap.standard;

import io.kkcoca.transfer.database.DatabaseVersionStatus;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.datasource.init.DatabasePopulatorUtils;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 目标库初始化模板，提供可由业务应用扩展的版本检查、初始化和升级入口。
 *
 * @author by AI.Coding
 * @date 2026-08-27
 */
public class TargetDatabaseInitializer {

    private static final Logger logger = LoggerFactory.getLogger(TargetDatabaseInitializer.class);

    private DataSource targetDataSource;

    private final DatabaseResolver databaseResolver = new DatabaseResolver();

    private List<String> requiredTables = Collections.emptyList();

    /**
     * 默认认为目标业务表由宿主应用管理，版本状态可直接放行。
     *
     * @return 默认就绪的版本状态
     */
    public DatabaseVersionStatus checkVersion() {
        return new DatabaseVersionStatus(true, null, null, false, "目标库业务表由宿主应用管理");
    }

    /**
     * 默认不初始化业务表，由宿主应用按需覆盖。
     *
     * @throws Exception 子类初始化失败时抛出
     */
    public void initialize() throws Exception {
        // 平台默认不假定任何业务表结构，避免自动执行产品 SQL。
    }

    /**
     * 默认不支持目标库升级，避免未实现升级时被误判为成功。
     *
     * @throws Exception 始终抛出不支持升级异常
     */
    public void upgrade() throws Exception {
        throw new UnsupportedOperationException("当前目标库初始化器未提供升级能力");
    }

    /**
     * 设置目标库数据源。
     *
     * @param targetDataSource 目标库数据源
     */
    public void setDataSource(DataSource targetDataSource) {
        this.targetDataSource = targetDataSource;
    }

    /**
     * 设置用于判断产品目标库是否已初始化的必需表。
     *
     * @param requiredTables 必需表列表
     */
    public void setRequiredTables(List<String> requiredTables) {
        this.requiredTables = Objects.isNull(requiredTables)
                ? Collections.<String>emptyList() : new ArrayList<String>(requiredTables);
    }

    /**
     * 按数据库方言执行平台提供的目标库初始化脚本。
     */
    protected final void initializeSchema() {
        DatabaseType databaseType = databaseResolver.resolve(targetDataSource);
        if (isInitialized(databaseType)) {
            logger.info("目标库基础表结构已存在，跳过重复初始化");
            return;
        }
        DatabaseDialect dialect = DatabaseDialects.get(databaseType);
        Resource initScript = resolveTargetInitScript(dialect);
        if (!initScript.exists()) {
            throw new IllegalStateException("目标库初始化脚本不存在: " + dialect.getTargetInitScriptPath());
        }

        logger.info("*************** 目标库表结构自动创建开始****************");
        executeSqlScript(initScript);
        logger.info("*************** 目标库表结构自动创建完成****************");
    }

    /**
     * 按顺序执行已计算好的升级步骤。
     *
     * @param steps 升级步骤列表
     * @throws Exception 升级脚本执行失败时抛出
     */
    protected final void executeUpgradeSteps(List<UpgradeStep> steps) throws Exception {
        if (Objects.isNull(steps) || steps.isEmpty()) {
            return;
        }
        for (UpgradeStep step : steps) {
            executeUpgradeStep(step);
        }
    }

    /**
     * 执行单个目标库升级步骤，子类可覆盖以扩展执行行为或测试失败分支。
     *
     * @param step 升级步骤
     * @throws Exception 升级脚本执行失败时抛出
     */
    protected void executeUpgradeStep(UpgradeStep step) throws Exception {
        if (Objects.isNull(step) || !StringUtils.hasText(step.getScriptNamespace())) {
            throw new IllegalArgumentException("升级步骤或升级脚本命名空间为空");
        }
        DatabaseType databaseType = databaseResolver.resolve(targetDataSource);
        String scriptPath = buildUpgradeScriptPath(step, databaseType);
        Resource scriptResource = resolveUpgradeScript(scriptPath);
        if (!scriptResource.exists()) {
            throw new IllegalStateException("升级脚本不存在: " + scriptPath);
        }

        logger.info("开始执行目标库升级步骤: version={}, script={}", step.getTargetVersion(), scriptPath);
        executeSqlScript(scriptResource);
        logger.info("目标库升级步骤执行完成: version={}, script={}", step.getTargetVersion(), scriptPath);
    }

    /**
     * 解析目标库初始化脚本资源，允许测试替换资源来源。
     *
     * @param dialect 数据库方言
     * @return 初始化脚本资源
     */
    protected Resource resolveTargetInitScript(DatabaseDialect dialect) {
        return new ClassPathResource(dialect.getTargetInitScriptPath());
    }

    /**
     * 解析目标库升级脚本资源，允许测试替换资源来源。
     *
     * @param scriptPath classpath 脚本路径
     * @return 升级脚本资源
     */
    protected Resource resolveUpgradeScript(String scriptPath) {
        return new ClassPathResource(scriptPath);
    }

    /**
     * 根据数据库方言构建升级脚本路径。
     *
     * @param step 升级步骤
     * @param databaseType 运行期数据库类型
     * @return classpath 下的升级脚本路径
     */
    protected String buildUpgradeScriptPath(UpgradeStep step, DatabaseType databaseType) {
        return DatabaseDialects.get(databaseType).getTargetUpgradeScriptPath(step.getScriptNamespace());
    }

    /**
     * 使用统一严格策略执行初始化或升级 SQL。
     *
     * @param script SQL 脚本资源
     */
    private void executeSqlScript(Resource script) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
        // 初始化和升级均要求完整成功，任何 SQL 错误都必须向外抛出。
        populator.setContinueOnError(false);
        populator.setSqlScriptEncoding("UTF-8");
        populator.addScript(script);
        DatabasePopulatorUtils.execute(populator, targetDataSource);
    }

    /**
     * 判断目标库是否已完成基础表初始化。
     *
     * @param databaseType 目标数据库类型
     * @return true 表示已初始化
     */
    private boolean isInitialized(DatabaseType databaseType) {
        DatabaseDialect dialect = DatabaseDialects.get(databaseType);
        try (Connection connection = targetDataSource.getConnection()) {
            if (requiredTables.isEmpty()) {
                return false;
            }
            int existingTableCount = 0;
            for (String tableName : requiredTables) {
                if (dialect.tableExists(connection, tableName)) {
                    existingTableCount++;
                }
            }
            if (existingTableCount == 0) {
                return false;
            }
            if (existingTableCount == requiredTables.size()) {
                return true;
            }
            throw new IllegalStateException("目标数据库基础表结构不完整，不能跳过初始化");
        } catch (SQLException e) {
            throw new IllegalStateException("检查目标库初始化状态失败", e);
        }
    }

    /**
     * 目标库升级步骤值类型，描述目标版本和对应 SQL 脚本命名空间。
     *
     * @author by AI.Coding
     * @date 2026-08-27
     */
    public static final class UpgradeStep {

        private final String targetVersion;

        private final String scriptNamespace;

        /**
         * 创建升级步骤。
         *
         * @param targetVersion 升级目标版本
         * @param scriptNamespace SQL 脚本命名空间
         */
        public UpgradeStep(String targetVersion, String scriptNamespace) {
            this.targetVersion = targetVersion;
            this.scriptNamespace = scriptNamespace;
        }

        /** @return 升级目标版本 */
        public String getTargetVersion() {
            return targetVersion;
        }

        /** @return SQL 脚本命名空间 */
        public String getScriptNamespace() {
            return scriptNamespace;
        }
    }
}
