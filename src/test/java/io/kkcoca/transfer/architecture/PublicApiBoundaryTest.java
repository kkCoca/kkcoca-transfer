package io.kkcoca.transfer.architecture;

import org.junit.Assert;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 验证第一期开源稳定 API 白名单、公开签名和外部消费者依赖边界。 */
public class PublicApiBoundaryTest {

    private static final String API_RESOURCE = "META-INF/kkcoca-transfer-public-api.txt";
    private static final String DOCUMENT_START = "<!-- kkcoca-public-api:start -->";
    private static final String DOCUMENT_END = "<!-- kkcoca-public-api:end -->";
    private static final Pattern ENGINE_TYPE_REFERENCE = Pattern.compile(
            "io\\.kkcoca\\.transfer(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+");
    private static final Set<String> RELEASE_BASELINE = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    "io.kkcoca.transfer.TransferEngine",
                    "io.kkcoca.transfer.TransferInstance",
                    "io.kkcoca.transfer.TransferRequest",
                    "io.kkcoca.transfer.TransferScheduler",
                    "io.kkcoca.transfer.EngineState",
                    "io.kkcoca.transfer.WindowTaskStarter",
                    "io.kkcoca.transfer.DispatchCompletionListener",
                    "io.kkcoca.transfer.definition.TransferRecord",
                    "io.kkcoca.transfer.definition.TransferObject",
                    "io.kkcoca.transfer.definition.TransferObject$Filter",
                    "io.kkcoca.transfer.definition.TransferObjectDefinition",
                    "io.kkcoca.transfer.definition.TransferObjectRelation",
                    "io.kkcoca.transfer.definition.TransferObjectRelation$ChildRelation",
                    "io.kkcoca.transfer.definition.TransferObjectRelation$RecursiveRelation",
                    "io.kkcoca.transfer.definition.TransferObjectFilter",
                    "io.kkcoca.transfer.definition.TransferFilterOperator",
                    "io.kkcoca.transfer.definition.CleanMode",
                    "io.kkcoca.transfer.dto.TaskExecuteResult",
                    "io.kkcoca.transfer.window.TimeWindow",
                    "io.kkcoca.transfer.control.enums.TaskStatus")));
    private static final File ENGINE_DIR = resolveEngineDir();

    @Test
    public void sourceManifestShouldMatchFrozenReleaseBaseline() throws Exception {
        Assert.assertEquals(RELEASE_BASELINE, loadSourceApiTypes());
    }

    @Test
    public void compiledManifestShouldMatchSourceManifest() throws Exception {
        Assert.assertEquals(loadSourceApiTypes(), loadClasspathApiTypes());
        File compiledManifest = new File(ENGINE_DIR,
                "target/classes/" + API_RESOURCE.replace('/', File.separatorChar));
        Assert.assertTrue("编译输出缺少公开 API 清单: " + compiledManifest,
                compiledManifest.isFile());
        Assert.assertEquals(loadSourceApiTypes(), loadApiTypes(compiledManifest));
    }

    @Test
    public void stablePublicApiShouldExistAndNotExposeInternalTypes() throws Exception {
        Set<String> apiTypes = loadSourceApiTypes();
        for (String className : apiTypes) {
            Class<?> type = Class.forName(className);
            Assert.assertTrue(className + " 必须为 public", Modifier.isPublic(type.getModifiers()));
            assertAllowedType(type.getGenericSuperclass(), apiTypes, className + " superclass");
            assertAllowedTypes(type.getGenericInterfaces(), apiTypes, className + " interface");
            inspectPublicMembers(type, apiTypes);
            for (Class<?> nestedType : type.getDeclaredClasses()) {
                if (Modifier.isPublic(nestedType.getModifiers())) {
                    Assert.assertTrue("公开嵌套 API 未加入白名单: " + nestedType.getName(),
                            apiTypes.contains(nestedType.getName()));
                }
            }
        }
    }

    @Test
    public void stablePublicApiSourcesShouldOnlyImportStableEngineTypes() throws Exception {
        Set<String> apiTypes = loadSourceApiTypes();
        Set<String> inspectedSources = new LinkedHashSet<String>();
        List<String> violations = new ArrayList<String>();
        File sourceRoot = new File(ENGINE_DIR, "src/main/java");
        for (String className : apiTypes) {
            String topLevelType = topLevelType(className);
            if (!inspectedSources.add(topLevelType)) {
                continue;
            }
            File source = new File(sourceRoot,
                    topLevelType.replace('.', File.separatorChar) + ".java");
            Assert.assertTrue("稳定 API 源码不存在: " + source, source.isFile());
            collectStableSourceImportViolations(source, apiTypes, violations);
        }
        Assert.assertTrue(violations.toString(), violations.isEmpty());
    }

    @Test
    public void packagedConsumerShouldOnlyReferenceStablePublicApi() throws Exception {
        File sourceDir = new File(ENGINE_DIR, "src/it/public-consumer/src");
        Assert.assertTrue("外部消费者源码必须存在", sourceDir.isDirectory());
        List<String> violations = new ArrayList<String>();
        collectConsumerReferenceViolations(sourceDir, loadSourceApiTypes(), violations);
        Assert.assertTrue(violations.toString(), violations.isEmpty());
    }

    @Test
    public void extensionPointDocumentShouldMatchSourceManifestExactly() throws Exception {
        File document = new File(ENGINE_DIR, "docs/extension-points.md");
        Assert.assertTrue("扩展点文档不存在", document.isFile());
        Assert.assertEquals(loadSourceApiTypes(), loadDocumentApiTypes(document));
    }

    private void inspectPublicMembers(Class<?> type, Set<String> apiTypes) {
        String owner = type.getName();
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (Modifier.isPublic(constructor.getModifiers())) {
                assertAllowedTypes(constructor.getGenericParameterTypes(), apiTypes,
                        owner + " constructor parameter");
                assertAllowedTypes(constructor.getGenericExceptionTypes(), apiTypes,
                        owner + " constructor throws");
            }
        }
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers())) {
                String location = owner + "#" + method.getName();
                assertAllowedType(method.getGenericReturnType(), apiTypes, location + " return");
                assertAllowedTypes(method.getGenericParameterTypes(), apiTypes, location + " parameter");
                assertAllowedTypes(method.getGenericExceptionTypes(), apiTypes, location + " throws");
            }
        }
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers())) {
                assertAllowedType(field.getGenericType(), apiTypes,
                        owner + "#" + field.getName());
            }
        }
    }

    private void assertAllowedTypes(Type[] types, Set<String> apiTypes, String location) {
        for (Type type : types) {
            assertAllowedType(type, apiTypes, location);
        }
    }

    private void assertAllowedType(Type type, Set<String> apiTypes, String location) {
        if (type == null) {
            return;
        }
        if (type instanceof Class<?>) {
            Class<?> value = (Class<?>) type;
            if (value.isArray()) {
                assertAllowedType(value.getComponentType(), apiTypes, location);
            } else if (!value.isPrimitive() && !isAllowedClass(value, apiTypes)) {
                Assert.fail(location + " 暴露非白名单类型 " + value.getName());
            }
        } else if (type instanceof ParameterizedType) {
            ParameterizedType value = (ParameterizedType) type;
            assertAllowedType(value.getRawType(), apiTypes, location);
            assertAllowedTypes(value.getActualTypeArguments(), apiTypes, location);
        } else if (type instanceof TypeVariable<?>) {
            assertAllowedTypes(((TypeVariable<?>) type).getBounds(), apiTypes, location);
        } else if (type instanceof WildcardType) {
            WildcardType value = (WildcardType) type;
            assertAllowedTypes(value.getUpperBounds(), apiTypes, location);
            assertAllowedTypes(value.getLowerBounds(), apiTypes, location);
        } else if (type instanceof GenericArrayType) {
            assertAllowedType(((GenericArrayType) type).getGenericComponentType(),
                    apiTypes, location);
        }
    }

    private boolean isAllowedClass(Class<?> type, Set<String> apiTypes) {
        String className = type.getName();
        return className.startsWith("java.")
                || className.startsWith("javax.")
                || apiTypes.contains(className);
    }

    private void collectConsumerReferenceViolations(File file, Set<String> apiTypes,
            List<String> violations) throws IOException {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    collectConsumerReferenceViolations(child, apiTypes, violations);
                }
            }
            return;
        }
        if (!file.getName().endsWith(".java")) {
            return;
        }
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = ENGINE_TYPE_REFERENCE.matcher(lines.get(index));
            while (matcher.find()) {
                String reference = matcher.group();
                if (!isStableReference(reference, apiTypes)) {
                    violations.add(file.getPath() + ":" + (index + 1)
                            + " references non-whitelist type " + reference);
                }
            }
        }
    }

    private boolean isStableReference(String reference, Set<String> apiTypes) {
        for (String apiType : apiTypes) {
            String sourceName = apiType.replace('$', '.');
            if (reference.equals(apiType) || reference.equals(sourceName)) {
                return true;
            }
            if (reference.startsWith(sourceName + ".")) {
                String suffix = reference.substring(sourceName.length() + 1);
                return !suffix.isEmpty() && Character.isLowerCase(suffix.charAt(0));
            }
        }
        return false;
    }

    private void collectStableSourceImportViolations(File source, Set<String> apiTypes,
            List<String> violations) throws IOException {
        List<String> lines = Files.readAllLines(source.toPath(), StandardCharsets.UTF_8);
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).trim();
            boolean staticImport = line.startsWith("import static io.kkcoca.transfer.");
            boolean regularImport = line.startsWith("import io.kkcoca.transfer.");
            if (!staticImport && !regularImport) {
                continue;
            }
            int prefixLength = staticImport ? "import static ".length() : "import ".length();
            String importedType = line.substring(prefixLength, line.length() - 1);
            if (!isStableReference(importedType, apiTypes)) {
                violations.add(source.getPath() + ":" + (index + 1)
                        + " imports non-whitelist Engine type " + importedType);
            }
        }
    }

    private String topLevelType(String className) {
        int nested = className.indexOf('$');
        return nested > 0 ? className.substring(0, nested) : className;
    }

    private Set<String> loadSourceApiTypes() throws IOException {
        File sourceManifest = new File(ENGINE_DIR, "src/main/resources/" + API_RESOURCE);
        Assert.assertTrue("源码公开 API 清单不存在: " + sourceManifest, sourceManifest.isFile());
        return loadApiTypes(sourceManifest);
    }

    private Set<String> loadClasspathApiTypes() throws IOException {
        InputStream input = getClass().getClassLoader().getResourceAsStream(API_RESOURCE);
        Assert.assertNotNull("类路径缺少公开 API 清单 " + API_RESOURCE, input);
        return loadApiTypes(input);
    }

    private Set<String> loadApiTypes(File file) throws IOException {
        try (InputStream input = Files.newInputStream(file.toPath())) {
            return loadApiTypes(input);
        }
    }

    private Set<String> loadApiTypes(InputStream input) throws IOException {
        Set<String> result = new LinkedHashSet<String>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String value = line.trim();
                if (!value.isEmpty() && !value.startsWith("#")) {
                    Assert.assertTrue("公开 API 清单存在重复类型 " + value, result.add(value));
                }
            }
        }
        return Collections.unmodifiableSet(result);
    }

    private Set<String> loadDocumentApiTypes(File document) throws IOException {
        List<String> lines = Files.readAllLines(document.toPath(), StandardCharsets.UTF_8);
        boolean inside = false;
        Set<String> result = new LinkedHashSet<String>();
        for (String line : lines) {
            String value = line.trim();
            if (DOCUMENT_START.equals(value)) {
                Assert.assertFalse("文档存在重复 API 白名单起始标记", inside);
                inside = true;
                continue;
            }
            if (DOCUMENT_END.equals(value)) {
                Assert.assertTrue("文档 API 白名单结束标记缺少起始标记", inside);
                inside = false;
                continue;
            }
            if (inside && value.startsWith("io.kkcoca.transfer.")) {
                Assert.assertTrue("文档 API 白名单存在重复类型 " + value, result.add(value));
            }
        }
        Assert.assertFalse("文档 API 白名单缺少结束标记", inside);
        Assert.assertFalse("文档 API 白名单不能为空", result.isEmpty());
        return Collections.unmodifiableSet(result);
    }

    private static File resolveEngineDir() {
        File current = new File(System.getProperty("user.dir")).getAbsoluteFile();
        while (current != null) {
            if (new File(current, "src/main/java").isDirectory()) {
                return current;
            }
            File direct = new File(current, "datatransfer-engine");
            if (new File(direct, "src/main/java").isDirectory()) {
                return direct;
            }
            current = current.getParentFile();
        }
        throw new IllegalStateException("无法定位 datatransfer-engine 工程目录");
    }
}
