package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer;
import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionManager;
import io.kkcoca.transfer.database.connection.ExternalDataSourceConnectionManager;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证高级数据库扩展的单点替换与多实现聚合 Bean 图。 */
public class AdvancedDatabaseExtensionContractTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KKCocaTransferAutoConfiguration.class))
            .withUserConfiguration(TestDataSources.class, AdvancedDatabaseExtensions.class);

    @Test
    public void shouldReplaceDatabaseInfrastructureAndAggregateContributors() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(DatabaseConnectionManager.class);
            assertThat(context.getBean(DatabaseConnectionManager.class))
                    .isSameAs(context.getBean("hostConnectionManager"));
            assertThat(context).doesNotHaveBean(ExternalDataSourceConnectionManager.class);
            assertThat(context).hasSingleBean(TargetDatabaseInitializer.class);
            assertThat(context.getBean(TargetDatabaseInitializer.class))
                    .isSameAs(context.getBean("hostTargetDatabaseInitializer"));

            SourceDatabaseTuningStrategy frameworkStrategy = context.getBean(
                    "postgresqlSourceDatabaseTuning", SourceDatabaseTuningStrategy.class);
            SourceDatabaseTuningStrategy hostStrategy = context.getBean(
                    "hostSourceDatabaseTuningStrategy", SourceDatabaseTuningStrategy.class);
            assertThat(context.getBeansOfType(SourceDatabaseTuningStrategy.class).values())
                    .contains(frameworkStrategy, hostStrategy);
            DatabaseEnvironmentChangedListener listener = context.getBean(
                    "hostDatabaseEnvironmentChangedListener",
                    DatabaseEnvironmentChangedListener.class);
            assertThat(context.getBeansOfType(DatabaseEnvironmentChangedListener.class).values())
                    .contains(listener);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class TestDataSources {
        @Bean(name = "sourceDataSource")
        DataSource sourceDataSource() { return dataSource("kkcoca-extension-source"); }
        @Bean(name = "targetDataSource")
        DataSource targetDataSource() { return dataSource("kkcoca-extension-target"); }
    }

    @Configuration(proxyBeanMethods = false)
    static class AdvancedDatabaseExtensions {
        @Bean
        DatabaseConnectionManager hostConnectionManager() {
            return new DatabaseConnectionManager() {
                @Override public void activate(DatabaseConfiguration configuration) { }
                @Override public void clear() { }
                @Override public boolean isAvailable() { return true; }
            };
        }

        @Bean
        TargetDatabaseInitializer hostTargetDatabaseInitializer() {
            return new TargetDatabaseInitializer();
        }

        @Bean
        SourceDatabaseTuningStrategy hostSourceDatabaseTuningStrategy() {
            return new SourceDatabaseTuningStrategy() {
                @Override public boolean supports(DatabaseType databaseType) { return false; }
                @Override public DatabaseTuningResult apply() {
                    return DatabaseTuningResult.success("host no-op");
                }
                @Override public DatabaseTuningResult restore(DatabaseDispatchEvent event) {
                    return DatabaseTuningResult.success("host no-op");
                }
            };
        }

        @Bean
        DatabaseEnvironmentChangedListener hostDatabaseEnvironmentChangedListener() {
            return event -> { };
        }
    }

    private static DataSource dataSource(String name) {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:file:" + name + "?mode=memory&cache=shared");
        dataSource.setSuppressClose(true);
        return dataSource;
    }
}
