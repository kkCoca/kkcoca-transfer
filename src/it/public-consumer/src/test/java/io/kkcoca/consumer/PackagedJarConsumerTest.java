package io.kkcoca.consumer;

import io.kkcoca.transfer.TransferEngine;
import io.kkcoca.transfer.TransferScheduler;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 验证外部 Spring Boot 工程只按 Maven 坐标消费发布 JAR。
 *
 * @author by AI.Coding
 * @date 2026-10-09
 */
public class PackagedJarConsumerTest {

    @Test
    public void shouldExposeLoadablePublicApiManifestFromPackagedJar() throws Exception {
        InputStream input = getClass().getClassLoader().getResourceAsStream(
                "META-INF/kkcoca-transfer-public-api.txt");
        Assert.assertNotNull("Packaged JAR should contain the public API manifest", input);
        Set<String> apiTypes = new LinkedHashSet<String>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String value = line.trim();
                if (!value.isEmpty() && !value.startsWith("#")) {
                    Assert.assertTrue("Duplicate public API type " + value, apiTypes.add(value));
                    Class.forName(value);
                }
            }
        }
        Assert.assertTrue(apiTypes.contains("io.kkcoca.transfer.TransferEngine"));
        Assert.assertTrue(apiTypes.contains("io.kkcoca.transfer.TransferInstance"));
        Assert.assertTrue(apiTypes.contains("io.kkcoca.transfer.TransferRequest"));
    }

    @Test
    public void shouldTransferRootAndChildThroughPackagedJar() {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(
                ConsumerSmokeApplication.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "spring.main.banner-mode=off",
                        "logging.level.root=WARN",
                        "datatransfer.engine.sync-threads=1",
                        "datatransfer.engine.max-claim-count=1")
                .run();
        try {
            JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
            JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
            createSchema(source);
            createSchema(target);
            source.update("insert into IT_ORDER (ID,STATUS) values (?,?)", 1L, "DONE");
            source.update("insert into IT_ORDER_ITEM (ID,ORDER_ID) values (?,?)", 11L, 1L);
            source.update("insert into IT_ORDER_ITEM (ID,ORDER_ID) values (?,?)", 12L, 1L);

            TransferScheduler scheduler = context.getBean(TransferScheduler.class);
            // scheduleImmediateDispatch 在 windowTimer 线程创建 Task 并启动调度
            Assert.assertTrue("立即调度应被接受", scheduler.scheduleImmediateDispatch());
            awaitTransferCompletion(target);

            Assert.assertEquals(1, count(target, "IT_ORDER"));
            Assert.assertEquals(2, count(target, "IT_ORDER_ITEM"));
            Assert.assertEquals(1, count(source, "IT_ORDER"));
            Assert.assertEquals(2, count(source, "IT_ORDER_ITEM"));
        } finally {
            context.close();
        }
    }

    /**
     * 等待异步调度把主对象和子对象写入目标库。
     *
     * <p>创建 Task 后批次经历 INIT→RUNNING→... 的异步领取窗口，仅凭
     * {@code hasActiveBatches()} 会在批次尚未被领取的瞬间误判为静默。改为轮询目标库
     * 产物是否达到期望，直接对齐“数据已转储”的验收事实，规避内部状态竞态。
     */
    private static void awaitTransferCompletion(JdbcTemplate target) {
        long deadline = System.currentTimeMillis() + 15000L;
        while (System.currentTimeMillis() < deadline) {
            if (count(target, "IT_ORDER") >= 1 && count(target, "IT_ORDER_ITEM") >= 2) {
                return;
            }
            try {
                Thread.sleep(20L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Waiting for packaged JAR task was interrupted", e);
            }
        }
    }

    private static void createSchema(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.execute("create table IT_ORDER (ID integer primary key, STATUS text)");
        jdbcTemplate.execute("create table IT_ORDER_ITEM "
                + "(ID integer primary key, ORDER_ID integer)");
    }

    private static int count(JdbcTemplate jdbcTemplate, String tableName) {
        return jdbcTemplate.queryForObject(
                "select count(*) from " + tableName, Integer.class);
    }
}
