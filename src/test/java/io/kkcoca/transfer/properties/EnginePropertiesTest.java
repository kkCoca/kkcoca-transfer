package io.kkcoca.transfer.properties;

import org.junit.Assert;
import org.junit.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** 数据转储引擎配置绑定测试。 */
public class EnginePropertiesTest {

    /** 规范的 kebab-case 配置应绑定并覆盖生产默认值。 */
    @Test
    public void propertiesShouldBindCanonicalEngineKeys() {
        new ApplicationContextRunner()
                .withUserConfiguration(TestConfiguration.class)
                .withPropertyValues("datatransfer.engine.sync-threads=6",
                        "datatransfer.engine.root-batch-size=2000",
                        "datatransfer.engine.tail-clean-concurrency.order-task=2",
                        "datatransfer.engine.tail-clean-concurrency.order-status-history=3")
                .run(context -> {
                    EngineProperties properties = context.getBean(EngineProperties.class);
                    Assert.assertEquals(Integer.valueOf(6), properties.getSyncThreads());
                    Assert.assertEquals(Integer.valueOf(2000), properties.getRootBatchSize());
                    Assert.assertEquals(2, properties.resolveTailCleanConcurrency("OrderTask", 1));
                    Assert.assertEquals(3, properties.resolveTailCleanConcurrency("OrderStatusHistory", 1));
                });
    }

    /** 未配置业务对象并行度时，开源引擎应使用定义提供的通用默认值。 */
    @Test
    public void missingPropertiesShouldUseValidatedDefaults() {
        EngineProperties properties = new EngineProperties();

        Assert.assertEquals(Integer.valueOf(8), properties.getSyncThreads());
        Assert.assertEquals(Integer.valueOf(500), properties.getRootBatchSize());
        Assert.assertEquals(1, properties.resolveTailCleanConcurrency("OrderTask", 1));
        Assert.assertEquals(1, properties.resolveTailCleanConcurrency("OrderStatusHistory", 1));
        Assert.assertEquals(1, properties.resolveTailCleanConcurrency("OtherObject", 1));
    }

    @Configuration
    @EnableConfigurationProperties(EngineProperties.class)
    static class TestConfiguration {
    }
}
