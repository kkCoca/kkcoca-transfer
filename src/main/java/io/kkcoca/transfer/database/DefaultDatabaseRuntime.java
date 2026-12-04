package io.kkcoca.transfer.database;

import io.kkcoca.transfer.control.init.ControlTableInitializer;
import io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer;
import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionException;
import io.kkcoca.transfer.database.connection.DatabaseConnectionManager;
import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;
import io.kkcoca.transfer.database.connection.DatabaseRole;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangeReason;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChanged;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentEventPublisher;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningCoordinator;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumSet;
import java.util.Objects;

/** 默认数据库运行环境，统一协调连接、Bootstrap、状态、调优和环境事件。 */
public final class DefaultDatabaseRuntime implements DatabaseRuntime {

    /** 数据库运行环境诊断日志。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultDatabaseRuntime.class);

    /** 负责源库、目标库连接的原子激活、清理和可用性判断。 */
    private final DatabaseConnectionManager connectionManager;

    /** 在源库准备转储任务控制表。 */
    private final ControlTableInitializer controlTableInitializer;

    /** 负责目标库初始化、升级和版本检查。 */
    private final TargetDatabaseInitializer targetDatabaseInitializer;

    /** 协调源库与目标库在不同调度阶段的调优和恢复。 */
    private final DatabaseTuningCoordinator tuningCoordinator;

    /** 在数据库环境身份变化后同步通知应用内监听器。 */
    private final DatabaseEnvironmentEventPublisher eventPublisher;

    /** 当前已经激活、可捕获并用于失败回滚的数据库环境。 */
    private DatabaseEnvironment environment = unconfiguredEnvironment("数据库未配置");

    /** 每次环境身份实际变化后递增的事件版本。 */
    private long environmentRevision;

    /**
     * 创建默认数据库运行环境。
     *
     * @param connectionManager 运行期连接管理器
     * @param controlTableInitializer 源库控制表初始化器
     * @param targetDatabaseInitializer 目标数据库初始化器
     * @param tuningCoordinator 源库和目标库调优协调器
     * @param eventPublisher 数据库环境切换事件发布器
     */
    public DefaultDatabaseRuntime(DatabaseConnectionManager connectionManager,
            ControlTableInitializer controlTableInitializer, TargetDatabaseInitializer targetDatabaseInitializer,
            DatabaseTuningCoordinator tuningCoordinator, DatabaseEnvironmentEventPublisher eventPublisher) {
        this.connectionManager = Objects.requireNonNull(connectionManager, "数据库连接管理器不能为空");
        this.controlTableInitializer = Objects.requireNonNull(controlTableInitializer, "源库控制表初始化器不能为空");
        this.targetDatabaseInitializer = Objects.requireNonNull(
                targetDatabaseInitializer, "目标数据库初始化器不能为空");
        this.tuningCoordinator = Objects.requireNonNull(tuningCoordinator, "数据库调优协调器不能为空");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "数据库环境事件发布器不能为空");
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void initialize(DatabaseConfiguration configuration) {
        if (Objects.isNull(configuration) || !configuration.isConfigured()) {
            environment = unconfiguredEnvironment("数据库未配置，跳过启动检查");
            return;
        }
        DatabaseStatus status = DatabaseStatus.configured("数据库已配置，等待启动检查");
        environment = new DatabaseEnvironment(configuration, status);
        if (!connectionManager.isAvailable()) {
            environment = new DatabaseEnvironment(configuration,
                    status.blocked("数据库配置存在但数据源初始化失败，跳过启动检查"));
            return;
        }
        try {
            status = initializeSourceControlTables(status);
            status = status.withVersionStatus(targetDatabaseInitializer.checkVersion());
            status = status.blocked(startupInspectionMessage(status));
        } catch (RuntimeException e) {
            String failureMessage = startupFailureMessage(e);
            LOGGER.warn("数据库启动检查失败，服务保持启动但数据库运行环境不可调度，异常类型={}",
                    e.getClass().getSimpleName());
            status = status.blocked(failureMessage);
        }
        environment = new DatabaseEnvironment(configuration, status);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized DatabaseStatus getStatus() {
        return environment.getStatus();
    }

    /** {@inheritDoc} */
    @Override
    public synchronized DatabaseEnvironment captureEnvironment() {
        return new DatabaseEnvironment(environment.getConfiguration(), environment.getStatus());
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void activate(DatabaseConfiguration configuration) {
        requireConfigured(configuration);
        DatabaseEnvironment previousEnvironment = captureEnvironment();
        restoreTuningBeforeEnvironmentSwitch();
        DatabaseStatus status = DatabaseStatus.configured("数据库环境已切换，开始执行迁移前准备");
        boolean sourceControlInitializationInProgress = false;
        try {
            switchConnections(new DatabaseEnvironment(configuration, status),
                    DatabaseEnvironmentChangeReason.ACTIVATED);
            sourceControlInitializationInProgress = true;
            status = initializeSourceControlTables(status);
            sourceControlInitializationInProgress = false;
            targetDatabaseInitializer.initialize();
            status = status.withVersionStatus(targetDatabaseInitializer.checkVersion());
            requirePreparedTarget(status);
            status = status.ready("数据转储数据库环境已就绪");
            environment = new DatabaseEnvironment(configuration, status);
        } catch (DatabaseConnectionException e) {
            environment = previousEnvironment;
            throw e;
        } catch (Exception e) {
            updateStatusAfterPreparationFailure(configuration, status, e);
            restoreAfterActivationFailure(previousEnvironment, e);
            if (sourceControlInitializationInProgress) {
                throw new DatabaseControlInitializationException("源库控制表初始化失败", e);
            }
            throw new IllegalStateException("数据库环境激活失败：" + e.getMessage(), e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void restoreEnvironment(DatabaseEnvironment previousEnvironment) {
        if (Objects.isNull(previousEnvironment)) {
            block("缺少可恢复的数据库环境");
            return;
        }
        DatabaseConfiguration configuration = previousEnvironment.getConfiguration();
        if (configuration.isConfigured()) {
            restoreTuningBeforeEnvironmentSwitch();
            switchConnections(new DatabaseEnvironment(configuration, previousEnvironment.getStatus()),
                    DatabaseEnvironmentChangeReason.RESTORED);
            if (previousEnvironment.getStatus().isSourceControlReady()) {
                controlTableInitializer.initializeSourceControlTables();
            }
            return;
        }
        DatabaseEnvironmentIdentity previousIdentity = environment.getIdentity();
        restoreTuningBeforeEnvironmentSwitch();
        connectionManager.clear();
        environment = unconfiguredEnvironment(previousEnvironment.getStatus().getMessage());
        publishEnvironmentChange(previousIdentity, environment.getIdentity(), DatabaseEnvironmentChangeReason.CLEARED);
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void upgradeTarget(DatabaseConfiguration configuration) {
        requireConfigured(configuration);
        DatabaseEnvironment previousEnvironment = captureEnvironment();
        restoreTuningBeforeEnvironmentSwitch();
        DatabaseStatus status = DatabaseStatus.configured("数据库环境已切换，开始升级目标库");
        try {
            switchConnections(new DatabaseEnvironment(configuration, status),
                    DatabaseEnvironmentChangeReason.ACTIVATED);
            status = initializeSourceControlTables(status);
            targetDatabaseInitializer.upgrade();
            status = status.withVersionStatus(targetDatabaseInitializer.checkVersion());
            requirePreparedTarget(status);
            status = status.ready("目标库升级完成，数据库环境已就绪");
            environment = new DatabaseEnvironment(configuration, status);
            publishEnvironmentChange(environment.getIdentity(), environment.getIdentity(),
                    EnumSet.of(DatabaseRole.TARGET), DatabaseEnvironmentChangeReason.TARGET_UPGRADED);
        } catch (DatabaseConnectionException e) {
            environment = previousEnvironment;
            throw e;
        } catch (Exception e) {
            environment = new DatabaseEnvironment(configuration, status.blocked(failureMessageOrDefault(e,
                    "目标库升级失败")));
            restoreAfterEnvironmentChangeFailure(previousEnvironment, e, "目标库升级");
            throw new IllegalStateException("目标库升级失败：" + failureMessageOrDefault(e, "未知异常"), e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public synchronized DatabaseTuningResult beforeDispatch() {
        DatabaseTuningResult result = tuningCoordinator.beforeDispatch();
        if (result.isBlockingFailure()) {
            block(result.getMessage());
        }
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized DatabaseTuningResult handleDispatchEvent(DatabaseDispatchEvent event) {
        DatabaseTuningResult result = tuningCoordinator.handle(event);
        if (!result.isSuccess() && event != DatabaseDispatchEvent.SYNC_DONE) {
            block(result.getMessage());
        }
        return result;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void block(String reason) {
        environment = new DatabaseEnvironment(
                environment.getConfiguration(), environment.getStatus().blocked(reason));
    }

    /**
     * 提交新的连接配置，并在事件发布前更新内部环境身份。
     *
     * @param nextEnvironment 目标数据库环境
     * @param reason 环境变化原因
     */
    private void switchConnections(DatabaseEnvironment nextEnvironment,
            DatabaseEnvironmentChangeReason reason) {
        DatabaseEnvironmentIdentity previousIdentity = environment.getIdentity();
        connectionManager.activate(nextEnvironment.getConfiguration());
        environment = nextEnvironment;
        publishEnvironmentChange(previousIdentity, nextEnvironment.getIdentity(), reason);
    }

    /**
     * 在数据库连接切换前恢复上一轮可能遗留的临时调优。
     */
    private void restoreTuningBeforeEnvironmentSwitch() {
        if (!environment.getStatus().isConfigured()) {
            return;
        }
        DatabaseTuningResult result = tuningCoordinator.handle(DatabaseDispatchEvent.ENVIRONMENT_SWITCH);
        if (!result.isSuccess()) {
            throw new IllegalStateException("数据库环境切换前恢复调优失败：" + result.getMessage());
        }
    }

    /**
     * 同步发布数据库环境变化事实。
     *
     * @param previous 原环境身份
     * @param current 新环境身份
     * @param reason 环境变化原因
     */
    private void publishEnvironmentChange(DatabaseEnvironmentIdentity previous,
            DatabaseEnvironmentIdentity current, DatabaseEnvironmentChangeReason reason) {
        publishEnvironmentChange(previous, current, changedRoles(previous, current), reason);
    }

    /**
     * 同步发布数据库角色连接或结构上下文变化事实。
     *
     * @param previous 原环境身份
     * @param current 新环境身份
     * @param affectedRoles 需要失效运行期缓存的数据库角色
     * @param reason 环境变化原因
     */
    private void publishEnvironmentChange(DatabaseEnvironmentIdentity previous,
            DatabaseEnvironmentIdentity current, EnumSet<DatabaseRole> affectedRoles,
            DatabaseEnvironmentChangeReason reason) {
        environmentRevision++;
        eventPublisher.publish(new DatabaseEnvironmentChanged(environmentRevision, previous, current,
                affectedRoles, reason));
    }

    /**
     * 计算本次环境切换发生变化的数据库角色。
     *
     * @param previous 原环境身份
     * @param current 新环境身份
     * @return 发生变化的数据库角色
     */
    private EnumSet<DatabaseRole> changedRoles(DatabaseEnvironmentIdentity previous,
            DatabaseEnvironmentIdentity current) {
        EnumSet<DatabaseRole> changedRoles = EnumSet.noneOf(DatabaseRole.class);
        if (!previous.getSource().equals(current.getSource())) {
            changedRoles.add(DatabaseRole.SOURCE);
        }
        if (!previous.getTarget().equals(current.getTarget())) {
            changedRoles.add(DatabaseRole.TARGET);
        }
        return changedRoles;
    }

    /**
     * 初始化源库控制表，并返回更新后的不可变状态。
     *
     * @param status 当前数据库状态
     * @return 源库控制表已就绪的状态
     */
    private DatabaseStatus initializeSourceControlTables(DatabaseStatus status) {
        controlTableInitializer.initializeSourceControlTables();
        return status.withSourceControlReady();
    }

    /**
     * 在迁移前准备失败后尽量补采版本状态，并保留原始失败原因。
     *
     * @param configuration 失败时使用的数据库配置
     * @param status 当前准备状态
     * @param failure 原始准备异常
     */
    private void updateStatusAfterPreparationFailure(DatabaseConfiguration configuration,
            DatabaseStatus status, Exception failure) {
        try {
            status = status.withVersionStatus(targetDatabaseInitializer.checkVersion());
        } catch (RuntimeException ignored) {
            // 保留原始准备失败原因，版本探测失败不能覆盖主因。
        }
        environment = new DatabaseEnvironment(configuration, status.blocked(failure.getMessage()));
    }

    /**
     * 激活失败后恢复请求前数据库环境，恢复失败时阻断运行环境。
     *
     * @param previousEnvironment 请求前数据库环境
     * @param activationFailure 原始激活异常
     */
    private void restoreAfterActivationFailure(DatabaseEnvironment previousEnvironment, Exception activationFailure) {
        restoreAfterEnvironmentChangeFailure(previousEnvironment, activationFailure, "数据库环境激活");
    }

    /**
     * 数据库环境变更失败后恢复请求前环境，恢复失败时阻断运行环境。
     *
     * @param previousEnvironment 请求前数据库环境
     * @param originalFailure 原始环境变更异常
     * @param operation 失败操作名称
     */
    private void restoreAfterEnvironmentChangeFailure(DatabaseEnvironment previousEnvironment,
            Exception originalFailure, String operation) {
        try {
            restoreEnvironment(previousEnvironment);
        } catch (RuntimeException restoreFailure) {
            originalFailure.addSuppressed(restoreFailure);
            block(operation + "失败且原环境恢复失败");
        }
    }

    /**
     * 生成不包含连接信息的启动失败状态说明。
     *
     * @param failure 启动检查异常
     * @return 脱敏后的稳定状态说明
     */
    private String startupFailureMessage(RuntimeException failure) {
        return "数据库启动检查失败（" + failure.getClass().getSimpleName() + "）";
    }

    /**
     * 优先保留业务异常说明，无说明时返回稳定默认值。
     *
     * @param failure 运行期异常
     * @param fallbackMessage 异常无消息时使用的稳定说明
     * @return 非空异常说明
     */
    private String failureMessageOrDefault(Exception failure, String fallbackMessage) {
        String message = failure.getMessage();
        return Objects.isNull(message) || message.trim().isEmpty()
                ? fallbackMessage + "（" + failure.getClass().getSimpleName() + "）" : message;
    }

    /**
     * 校验目标库版本是否满足迁移要求。
     *
     * @param status 当前数据库状态
     */
    private void requirePreparedTarget(DatabaseStatus status) {
        if (!status.isTargetPrepared() || status.hasVersionConflict()) {
            throw new IllegalStateException(status.getMessage());
        }
    }

    /**
     * 校验源库和目标库连接配置是否完整。
     *
     * @param configuration 待校验数据库配置
     */
    private void requireConfigured(DatabaseConfiguration configuration) {
        if (Objects.isNull(configuration) || !configuration.isConfigured()) {
            throw new IllegalArgumentException("源库和目标库配置不能为空");
        }
    }

    /**
     * 生成启动只读检查后的状态说明。
     *
     * @param status 启动检查状态
     * @return 启动检查说明
     */
    private String startupInspectionMessage(DatabaseStatus status) {
        if (status.isTargetPrepared() && !status.hasVersionConflict()) {
            return "启动检查完成，需执行迁移前准备确认目标库结构后才能就绪";
        }
        return status.getMessage();
    }

    /**
     * 创建未配置数据库环境。
     *
     * @param message 状态说明
     * @return 未配置数据库环境
     */
    private static DatabaseEnvironment unconfiguredEnvironment(String message) {
        return new DatabaseEnvironment(
                new DatabaseConfiguration(null, null), DatabaseStatus.unconfigured(message));
    }
}
