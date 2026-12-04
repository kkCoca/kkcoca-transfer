package io.kkcoca.consumer;

import io.kkcoca.transfer.TransferEngine;
import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.TransferScheduler;
import io.kkcoca.transfer.WindowTaskStarter;
import io.kkcoca.transfer.definition.TransferObject;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.Map;

/**
 * 独立 Maven 工程中的最小 KKCoca Transfer 宿主。
 *
 * @author by AI.Coding
 * @date 2026-10-09
 */
@SpringBootApplication(exclude = LiquibaseAutoConfiguration.class)
public class ConsumerSmokeApplication {

    /** 允许开发者单独启动夹具排查自动配置问题。 */
    public static void main(String[] args) {
        SpringApplication.run(ConsumerSmokeApplication.class, args);
    }

    @Bean(name = "sourceDataSource")
    DataSource sourceDataSource() {
        return sqliteDataSource("kkcoca-public-consumer-source");
    }

    @Bean(name = "targetDataSource")
    DataSource targetDataSource() {
        return sqliteDataSource("kkcoca-public-consumer-target");
    }

    @Bean
    TransferInstance<OrderRecord> orderTransferInstance() {
        return new OrderTransferInstance();
    }

    /**
     * 宿主编排最小实现：按框架契约向调度器提供 {@link WindowTaskStarter}，
     * 声明本次冒烟转储的业务范围参数。调度器只负责窗口状态机，
     * TransferRequest 始终由宿主基于运行期配置生成。
     */
    @Bean
    SmartInitializingSingleton consumerWindowTaskStarter(TransferEngine transferEngine,
            TransferScheduler transferScheduler) {
        return () -> transferScheduler.setWindowTaskStarter(new WindowTaskStarter() {
            @Override
            public TaskExecuteResult startWindowTask() {
                return transferEngine.createTask(smokeRequest());
            }

            @Override
            public TaskExecuteResult startImmediateTask() {
                return transferEngine.createTask(smokeRequest());
            }
        });
    }

    private static TransferRequest smokeRequest() {
        TransferRequest request = new TransferRequest();
        request.setTransferKey("public-consumer-order");
        request.setTaskName("consumerSmoke");
        request.parameter("status", "DONE");
        return request;
    }

    private static DataSource sqliteDataSource(String name) {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:file:" + name + "?mode=memory&cache=shared");
        dataSource.setSuppressClose(true);
        return dataSource;
    }

    /** 外部应用定义的主对象。 */
    @TransferObject(objectType = "ConsumerOrder", tableName = "IT_ORDER")
    public static class OrderRecord extends TransferRecord {
    }

    /** 外部应用定义的子对象。 */
    @TransferObject(objectType = "ConsumerOrderItem", tableName = "IT_ORDER_ITEM")
    public static class OrderItemRecord extends TransferRecord {
    }

    /** 外部应用自己的代码级转储定义。 */
    static final class OrderTransferInstance extends TransferInstance<OrderRecord> {

        private static final TransferObjectDefinition<OrderRecord> ORDER =
                TransferObjectDefinition.from(OrderRecord.class);
        private static final TransferObjectDefinition<OrderItemRecord> ORDER_ITEM =
                TransferObjectDefinition.from(OrderItemRecord.class);

        @Override
        public String key() {
            return "public-consumer-order";
        }

        @Override
        public TransferObjectDefinition<OrderRecord> rootDefinition() {
            return ORDER;
        }

        @Override
        public TransferObjectRelation<OrderRecord, Void> definitionRelation() {
            return TransferObjectRelation.relation(ORDER)
                    .children(ORDER_ITEM, OrderRecord::getId, "ORDER_ID")
                    .end();
        }

        @Override
        public String buildRootIdSql(TransferRequest request) {
            return "select ID from IT_ORDER where STATUS=:status order by ID";
        }

        @Override
        public Map<String, Object> buildRootIdParameters(TransferRequest request) {
            return Collections.<String, Object>singletonMap(
                    "status", request.parameter("status", String.class));
        }
    }
}
