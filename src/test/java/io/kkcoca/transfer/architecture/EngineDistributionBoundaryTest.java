package io.kkcoca.transfer.architecture;

import io.kkcoca.transfer.database.bootstrap.liquibase.DmDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.GbaseDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.KingbaseDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.OscarDatabase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Protects the source and compiled distribution boundary of the open-source engine module. */
public class EngineDistributionBoundaryTest {

    private static final File ENGINE_DIR = resolveEngineDir();
    private static final File SOURCE_DIR = new File(ENGINE_DIR, "src/main/java");
    private static final File TEST_SOURCE_DIR = new File(ENGINE_DIR, "src/test/java");
    private static final File RESOURCE_DIR = new File(ENGINE_DIR, "src/main/resources");
    private static final File OUTPUT_DIR = new File(ENGINE_DIR, "target/classes");

    @Test
    public void productionSourcesShouldStayInsidePublicNamespace() throws IOException {
        List<String> violations = new ArrayList<String>();
        collectSourceViolations(SOURCE_DIR, violations);
        Assert.assertTrue(violations.toString(), violations.isEmpty());
    }

    @Test
    public void testSourcesShouldStayInsidePublicNamespace() throws IOException {
        List<String> violations = new ArrayList<String>();
        collectTestSourceViolations(TEST_SOURCE_DIR, violations);
        Assert.assertTrue(violations.toString(), violations.isEmpty());
    }

    @Test
    public void compiledOutputShouldNotContainProductClassesOrResources() {
        Assert.assertTrue(new File(OUTPUT_DIR, "io/kkcoca/transfer").isDirectory());
        Assert.assertFalse(new File(OUTPUT_DIR, "com").exists());
        Assert.assertFalse(new File(OUTPUT_DIR, "sql/init").exists());
        Assert.assertFalse(new File(OUTPUT_DIR, "sql/upgrade").exists());
    }

    @Test
    public void distributionShouldContainAutoConfigurationAndDatabaseControlAssets() {
        Assert.assertTrue(new File(OUTPUT_DIR, "META-INF/spring.factories").isFile());
        Assert.assertTrue(new File(OUTPUT_DIR, "META-INF/services/liquibase.database.Database").isFile());
        for (String database : Arrays.asList(
                "DM", "GBASE", "KINGBASE", "MYSQL", "ORACLE", "OSCAR", "POSTGRESQL", "SQLITE", "SQLSERVER")) {
            Assert.assertTrue(database, new File(OUTPUT_DIR, "sql/control/" + database + ".sql").isFile());
        }
    }

    @Test
    public void liquibaseShouldLoadDomesticDatabaseExtensionsThroughSpi() {
        Set<Class<?>> implementations = new HashSet<Class<?>>();
        for (Database database : DatabaseFactory.getInstance().getImplementedDatabases()) {
            implementations.add(database.getClass());
        }
        Assert.assertTrue(implementations.contains(DmDatabase.class));
        Assert.assertTrue(implementations.contains(GbaseDatabase.class));
        Assert.assertTrue(implementations.contains(KingbaseDatabase.class));
        Assert.assertTrue(implementations.contains(OscarDatabase.class));
    }
    @Test
    public void sourceResourcesShouldNotContainProductBootstrapScripts() {
        Assert.assertFalse(new File(RESOURCE_DIR, "sql/init").exists());
        Assert.assertFalse(new File(RESOURCE_DIR, "sql/upgrade").exists());
    }

    private void collectSourceViolations(File file, List<String> violations) throws IOException {
        if (!file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (Objects.nonNull(children)) {
                for (File child : children) {
                    collectSourceViolations(child, violations);
                }
            }
            return;
        }
        if (!file.getName().endsWith(".java")) {
            return;
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        boolean publicPackage = false;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).trim();
            if (line.startsWith("package ")) {
                publicPackage = line.startsWith("package io.kkcoca.transfer");
            }
        }
        if (!publicPackage) {
            violations.add(file.getPath() + ": package must start with io.kkcoca.transfer");
        }
    }

    private void collectTestSourceViolations(File file, List<String> violations) throws IOException {
        if (!file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (Objects.nonNull(children)) {
                for (File child : children) {
                    collectTestSourceViolations(child, violations);
                }
            }
            return;
        }
        if (!file.getName().endsWith(".java")) {
            return;
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        boolean publicPackage = false;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).trim();
            if (line.startsWith("package ")) {
                publicPackage = line.startsWith("package io.kkcoca.transfer");
            }
        }
        if (!publicPackage) {
            violations.add(file.getPath() + ": test package must start with io.kkcoca.transfer");
        }
    }

    private static File resolveEngineDir() {
        File current = new File(System.getProperty("user.dir")).getAbsoluteFile();
        if ("datatransfer-engine".equals(current.getName())) {
            return current;
        }
        File engine = new File(current, "datatransfer-engine");
        if (engine.isDirectory()) {
            return engine;
        }
        return current;
    }
}
