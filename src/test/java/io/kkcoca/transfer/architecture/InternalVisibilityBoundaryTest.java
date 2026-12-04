package io.kkcoca.transfer.architecture;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** 锁定已经证明无需跨包访问的内部实现类型。 */
public class InternalVisibilityBoundaryTest {

    private static final File ENGINE_DIR = resolveEngineDir();
    private static final List<InternalType> PACKAGE_PRIVATE_TYPES = Arrays.asList(
            new InternalType("io.kkcoca.transfer.task.StatusUpdateFailure"),
            new InternalType("io.kkcoca.transfer.window.DailyCronWindowValidator"),
            new InternalType("io.kkcoca.transfer.stage.clean.ItemCleanAttempt"));

    @Test
    public void provenInternalTypesShouldRemainPackagePrivate() throws Exception {
        for (InternalType internalType : PACKAGE_PRIVATE_TYPES) {
            Class<?> type = Class.forName(internalType.className);
            Assert.assertFalse(internalType.className + " 不得重新公开",
                    Modifier.isPublic(type.getModifiers()));
        }
    }

    @Test
    public void packagePrivateTypesShouldNotBeReferencedAcrossPackages() throws Exception {
        List<String> violations = new ArrayList<String>();
        List<File> roots = Arrays.asList(
                new File(ENGINE_DIR, "src/main/java"),
                new File(ENGINE_DIR, "src/test/java"));
        for (InternalType internalType : PACKAGE_PRIVATE_TYPES) {
            for (File root : roots) {
                collectCrossPackageReferences(root, internalType, violations);
            }
        }
        Assert.assertTrue(violations.toString(), violations.isEmpty());
    }

    private void collectCrossPackageReferences(File file, InternalType internalType,
            List<String> violations) throws IOException {
        if (!file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (Objects.nonNull(children)) {
                for (File child : children) {
                    collectCrossPackageReferences(child, internalType, violations);
                }
            }
            return;
        }
        if (!file.getName().endsWith(".java")) {
            return;
        }
        if (file.getName().equals(getClass().getSimpleName() + ".java")) {
            return;
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        String sourcePackage = sourcePackage(lines);
        if (internalType.packageName.equals(sourcePackage)) {
            return;
        }
        for (int index = 0; index < lines.size(); index++) {
            if (containsTypeReference(lines.get(index), internalType)) {
                violations.add(file.getPath() + ":" + (index + 1)
                        + " references package-private " + internalType.className);
            }
        }
    }

    private boolean containsTypeReference(String line, InternalType internalType) {
        return line.contains(internalType.className)
                || line.matches(".*\\b" + internalType.simpleName + "\\b.*");
    }

    private String sourcePackage(List<String> lines) {
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("package ") && line.endsWith(";")) {
                return line.substring("package ".length(), line.length() - 1).trim();
            }
        }
        return "";
    }

    private static File resolveEngineDir() {
        File current = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while (Objects.nonNull(current)) {
            if (new File(current, "src/main/java").isDirectory()) {
                return current;
            }
            current = current.getParentFile();
        }
        throw new IllegalStateException("无法定位 datatransfer-engine 工程目录");
    }

    private static final class InternalType {
        private final String className;
        private final String packageName;
        private final String simpleName;

        private InternalType(String className) {
            this.className = className;
            int separator = className.lastIndexOf('.');
            this.packageName = className.substring(0, separator);
            this.simpleName = className.substring(separator + 1);
        }
    }
}
