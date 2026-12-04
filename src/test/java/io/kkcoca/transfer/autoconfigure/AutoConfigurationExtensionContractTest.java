package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener;
import io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy;
import io.kkcoca.transfer.stage.clean.ObjectCleaner;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.task.TaskEngine;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 验证自动配置扩展点的替换、聚合、整链退让和内部实现契约。 */
public class AutoConfigurationExtensionContractTest {

    private static final String RESOURCE = "META-INF/kkcoca-transfer-extension-contract.txt";
    private static final String DOC_START = "<!-- kkcoca-extension-contract:start -->";
    private static final String DOC_END = "<!-- kkcoca-extension-contract:end -->";

    private static final Set<String> EXPECTED_LINES = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "aggregate|io.kkcoca.transfer.TransferInstance|business-definition|All application TransferInstance beans are collected by key; duplicate keys fail startup.",
                    "replace|io.kkcoca.transfer.TransferEngine|public-facade|A user bean replaces only the default facade; the internal execution chain remains auto-configured.",
                    "replace-whole|io.kkcoca.transfer.task.TaskEngine|engine|A user TaskEngine makes the root auto-configuration back off; the user owns the complete engine chain.",
                    "replace|io.kkcoca.transfer.database.connection.DatabaseConnectionManager|advanced-database|A user manager replaces ExternalDataSourceConnectionManager; external-data-source startup initialization is no longer auto-configured.",
                    "replace|io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer|advanced-database|A user initializer replaces the default target initializer and owns target preparation semantics.",
                    "replace-by-name|org.springframework.jdbc.core.JdbcTemplate|database-infrastructure|sourceJdbcTemplate and targetJdbcTemplate may be supplied by name; both names are required by the default chain.",
                    "replace-by-name|org.springframework.transaction.PlatformTransactionManager|database-infrastructure|sourceTransactionManager and targetTransactionManager may be supplied by name; both names are required by the default chain.",
                    "aggregate|io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy|advanced-database|All matching strategies are applied in Spring order; runtime strategy failures are downgraded by SourceDatabaseTuning.",
                    "aggregate|io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener|advanced-database|All listeners are invoked synchronously in Spring order; a listener failure blocks the environment change.",
                    "internal|io.kkcoca.transfer.stage.sync.SyncReader|execution-stage|Default implementation only; no replacement or decoration contract in 0.x.",
                    "internal|io.kkcoca.transfer.stage.sync.SyncWriter|execution-stage|Default implementation only; no replacement or decoration contract in 0.x.",
                    "internal|io.kkcoca.transfer.stage.clean.ObjectCleaner|execution-stage|Default implementation only; no replacement or decoration contract in 0.x.",
                    "internal|io.kkcoca.transfer.stage.verify.Verifier|execution-stage|DefaultVerifier remains framework-owned; no replacement or decoration contract in 0.x.",
                    "internal|io.kkcoca.transfer.task.BatchExecutor|execution-stage|Framework-owned batch execution and recovery coordinator.",
                    "internal|io.kkcoca.transfer.control.service.ControlService|control-ledger|Framework-owned Task/Batch/Item ledger boundary.")));

    @Test
    public void resourceClasspathAndDocumentShouldMatchFrozenContract() throws Exception {
        Set<String> source = load(new File("src/main/resources/" + RESOURCE));
        Assert.assertEquals(EXPECTED_LINES, source);
        InputStream classpath = getClass().getClassLoader().getResourceAsStream(RESOURCE);
        Assert.assertNotNull("发布 classpath 缺少扩展契约清单", classpath);
        Assert.assertEquals(EXPECTED_LINES, load(classpath));
        Assert.assertEquals(EXPECTED_LINES, loadDocument(new File(
                "docs/auto-configuration-contract.md")));
    }

    @Test
    public void rootConfigurationShouldDeclareWholeEngineReplacement() {
        ConditionalOnMissingBean condition =
                KKCocaTransferAutoConfiguration.class.getAnnotation(ConditionalOnMissingBean.class);
        Assert.assertNotNull(condition);
        Assert.assertArrayEquals(new Class<?>[]{TaskEngine.class}, condition.value());
        Assert.assertNotNull(KKCocaTransferAutoConfiguration.class.getAnnotation(ConditionalOnBean.class));
    }

    @Test
    public void replacePointsShouldKeepTheirDeclaredConditions() {
        Assert.assertArrayEquals(new Class<?>[]{TargetDatabaseInitializer.class},
                condition(TransferDatabaseConfiguration.class, "targetDatabaseInitializer").value());
        Assert.assertNotNull(condition(TransferDatabaseConfiguration.class,
                "databaseConnectionManager"));
    }

    @Test
    public void aggregatePointsShouldRemainCollectionBased() {
        Assert.assertTrue(hasList(beanMethod(TransferExecutionConfiguration.class,
                "transferInstanceRegistry"), TransferInstance.class));
        Method runtime = beanMethod(TransferDatabaseConfiguration.class, "databaseRuntime");
        Assert.assertTrue(hasList(runtime, SourceDatabaseTuningStrategy.class));
        Assert.assertTrue(hasList(runtime, DatabaseEnvironmentChangedListener.class));
    }

    @Test
    public void executionStageBeansShouldHaveNoBackoffContract() {
        for (String beanName : Arrays.asList("syncReader", "syncWriter", "itemCleanExecutor",
                "batchExecutor")) {
            Assert.assertNull(beanName + " 不能声明任何 ConditionalOnMissingBean 退让语义",
                    beanMethod(TransferExecutionConfiguration.class, beanName)
                            .getAnnotation(ConditionalOnMissingBean.class));
        }
    }

    @Test
    public void verifierAndCleanerShouldNotBeBeanInputsOrOutputs() {
        for (Method method : TransferExecutionConfiguration.class.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(Bean.class)) {
                continue;
            }
            Assert.assertFalse("ObjectCleaner 不能成为 Bean 返回或包装类型",
                    references(method.getGenericReturnType(), ObjectCleaner.class));
            Assert.assertFalse("Verifier 不能成为 Bean 返回或包装类型",
                    references(method.getGenericReturnType(), Verifier.class));
            for (Type parameter : method.getGenericParameterTypes()) {
                Assert.assertFalse("ObjectCleaner 不能成为 Bean 直接或泛型注入扩展点",
                        references(parameter, ObjectCleaner.class));
                Assert.assertFalse("Verifier 不能成为 Bean 直接或泛型注入扩展点",
                        references(parameter, Verifier.class));
            }
        }
    }

    private boolean references(Type type, Class<?> expected) {
        if (type instanceof Class<?>) {
            Class<?> value = (Class<?>) type;
            return expected.isAssignableFrom(value)
                    || value.isArray() && references(value.getComponentType(), expected);
        }
        if (type instanceof ParameterizedType) {
            ParameterizedType value = (ParameterizedType) type;
            if (references(value.getRawType(), expected)) {
                return true;
            }
            for (Type argument : value.getActualTypeArguments()) {
                if (references(argument, expected)) {
                    return true;
                }
            }
        } else if (type instanceof GenericArrayType) {
            return references(((GenericArrayType) type).getGenericComponentType(), expected);
        } else if (type instanceof WildcardType) {
            WildcardType value = (WildcardType) type;
            for (Type bound : value.getUpperBounds()) {
                if (references(bound, expected)) {
                    return true;
                }
            }
            for (Type bound : value.getLowerBounds()) {
                if (references(bound, expected)) {
                    return true;
                }
            }
        } else if (type instanceof TypeVariable<?>) {
            for (Type bound : ((TypeVariable<?>) type).getBounds()) {
                if (references(bound, expected)) {
                    return true;
                }
            }
        }
        return false;
    }

    private ConditionalOnMissingBean condition(Class<?> owner, String name) {
        ConditionalOnMissingBean condition = beanMethod(owner, name)
                .getAnnotation(ConditionalOnMissingBean.class);
        Assert.assertNotNull(owner.getSimpleName() + "#" + name + " 缺少退让条件", condition);
        return condition;
    }

    private Method beanMethod(Class<?> owner, String name) {
        for (Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.isAnnotationPresent(Bean.class)) {
                return method;
            }
        }
        throw new AssertionError("未找到 Bean 方法: " + owner.getName() + "#" + name);
    }

    private boolean hasList(Method method, Class<?> expected) {
        for (Type type : method.getGenericParameterTypes()) {
            if (type instanceof ParameterizedType) {
                ParameterizedType list = (ParameterizedType) type;
                Type argument = list.getActualTypeArguments()[0];
                boolean matches = argument.equals(expected)
                        || argument instanceof ParameterizedType
                        && ((ParameterizedType) argument).getRawType().equals(expected);
                if (list.getRawType().equals(List.class) && matches) {
                    return true;
                }
            }
        }
        return false;
    }

    private Set<String> load(File file) throws IOException {
        Assert.assertTrue("契约文件不存在: " + file, file.isFile());
        return parse(Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }

    private Set<String> load(InputStream input) throws IOException {
        Set<String> lines = new LinkedHashSet<String>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                add(lines, line);
            }
        }
        return lines;
    }

    private Set<String> loadDocument(File document) throws IOException {
        List<String> lines = Files.readAllLines(document.toPath(), StandardCharsets.UTF_8);
        int start = lines.indexOf(DOC_START);
        int end = lines.indexOf(DOC_END);
        Assert.assertTrue("扩展契约文档缺少机器块开始标记", start >= 0);
        Assert.assertTrue("扩展契约文档缺少机器块结束标记", end > start);
        return parse(lines.subList(start + 1, end));
    }

    private Set<String> parse(List<String> rawLines) {
        Set<String> lines = new LinkedHashSet<String>();
        for (String line : rawLines) {
            add(lines, line);
        }
        return lines;
    }

    private void add(Set<String> lines, String raw) {
        String line = raw.trim();
        if (!line.isEmpty() && !line.startsWith("#")) {
            Assert.assertEquals("扩展契约行格式错误: " + line, 4, line.split("\\|", -1).length);
            Assert.assertTrue("扩展契约重复: " + line, lines.add(line));
        }
    }
}
