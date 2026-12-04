package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.properties.EngineProperties;
import io.kkcoca.transfer.task.TaskEngine;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * KKCoca Transfer 唯一自动配置入口。
 *
 * <p>宿主只感知这一入口；Engine 内部装配按责任域拆分，并继续作为一个整体退让。</p>
 *
 * @author by AI.Coding
 * @date 2026-06-04
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(name = {"sourceDataSource", "targetDataSource"})
@ConditionalOnMissingBean(TaskEngine.class)
@EnableConfigurationProperties(EngineProperties.class)
@Import({
        TransferDatabaseConfiguration.class,
        TransferControlConfiguration.class,
        TransferExecutionConfiguration.class
})
public class KKCocaTransferAutoConfiguration {
}
