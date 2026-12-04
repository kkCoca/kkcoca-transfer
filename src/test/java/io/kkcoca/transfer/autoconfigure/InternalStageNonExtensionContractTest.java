package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.stage.clean.DefaultObjectCleaner;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.clean.ObjectCleanResult;
import io.kkcoca.transfer.stage.clean.ObjectCleaner;
import io.kkcoca.transfer.stage.verify.DefaultVerifier;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.stage.verify.VerifyResult;
import io.kkcoca.transfer.task.BatchExecutor;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** 证明宿主同类型 Bean 不会进入第一期内部 Verify/Cleaner 执行链。 */
public class InternalStageNonExtensionContractTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KKCocaTransferAutoConfiguration.class))
            .withUserConfiguration(TestDataSources.class, HostInternalStageBeans.class);

    @Test
    public void shouldKeepFrameworkVerifierAndCleanerWhenHostDeclaresSameTypes() {
        contextRunner.run(context -> {
            Verifier hostVerifier = context.getBean("hostVerifier", Verifier.class);
            ObjectCleaner hostCleaner = context.getBean("hostCleaner", ObjectCleaner.class);
            Object actualVerifier = ReflectionTestUtils.getField(
                    context.getBean(BatchExecutor.class), "verifier");
            Object actualCleaner = ReflectionTestUtils.getField(
                    context.getBean(ItemCleanExecutor.class), "objectCleaner");

            assertThat(actualVerifier).isInstanceOf(DefaultVerifier.class).isNotSameAs(hostVerifier);
            assertThat(actualCleaner).isInstanceOf(DefaultObjectCleaner.class).isNotSameAs(hostCleaner);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class HostInternalStageBeans {
        @Bean
        Verifier hostVerifier() { return batchId -> VerifyResult.failure("must not be used"); }
        @Bean
        ObjectCleaner hostCleaner() {
            return request -> ObjectCleanResult.failed("must not be used");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TestDataSources {
        @Bean(name = "sourceDataSource")
        DataSource sourceDataSource() { return dataSource("kkcoca-internal-source"); }
        @Bean(name = "targetDataSource")
        DataSource targetDataSource() { return dataSource("kkcoca-internal-target"); }
    }

    private static DataSource dataSource(String name) {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:file:" + name + "?mode=memory&cache=shared");
        dataSource.setSuppressClose(true);
        return dataSource;
    }
}
