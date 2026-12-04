package io.kkcoca.transfer.task;

import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import org.springframework.beans.factory.SmartInitializingSingleton;

import java.util.Objects;

/** 默认外部双数据源场景的运行态启动器。 */
public final class TransferEngineInitializer implements SmartInitializingSingleton {

    private static final DatabaseConnectionConfiguration SOURCE = externalEndpoint("external:source");
    private static final DatabaseConnectionConfiguration TARGET = externalEndpoint("external:target");

    private final DatabaseRuntime databaseRuntime;
    private final TaskWindowScheduler taskWindowScheduler;

    public TransferEngineInitializer(DatabaseRuntime databaseRuntime,
                                     TaskWindowScheduler taskWindowScheduler) {
        this.databaseRuntime = Objects.requireNonNull(databaseRuntime, "数据库运行环境不能为空");
        this.taskWindowScheduler = Objects.requireNonNull(taskWindowScheduler, "任务调度器不能为空");
    }

    @Override
    public void afterSingletonsInstantiated() {
        databaseRuntime.activate(new DatabaseConfiguration(SOURCE, TARGET));
        taskWindowScheduler.resumeIncompleteTasks();
    }

    private static DatabaseConnectionConfiguration externalEndpoint(String identity) {
        return new DatabaseConnectionConfiguration(null, null, null, identity, null, null, null);
    }
}
