package io.kkcoca.transfer.definition;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** {@link TransferObjectRelation} 编译期类型安全契约测试。 */
class TransferObjectRelationTypeSafetyTest {

    @TempDir
    Path compilationOutput;

    @Test
    void shouldCompileMultiLevelAndRecursiveRelationsWithCurrentNodeResolvers() throws IOException {
        CompilationResult result = compile("ValidRelationDefinition", source(
                "public final class ValidRelationDefinition {",
                "  static final class Root extends TransferRecord {}",
                "  static final class Child extends TransferRecord {}",
                "  static final class Grandchild extends TransferRecord {}",
                "  static void define() {",
                "    TransferObjectDefinition<Root> root = TransferObjectDefinition.of(\"root\", \"T_ROOT\", Root.class);",
                "    TransferObjectDefinition<Child> child = TransferObjectDefinition.of(\"child\", \"T_CHILD\", Child.class);",
                "    TransferObjectDefinition<Grandchild> grandchild = TransferObjectDefinition.of(\"grandchild\", \"T_GRANDCHILD\", Grandchild.class);",
                "    TransferObjectRelation.relation(root)",
                "        .children(child, Root::getId, \"ROOT_ID\")",
                "          .children(grandchild, Child::getId, \"CHILD_ID\")",
                "            .recursive(root, Grandchild::getId, \"ID\")",
                "          .end()",
                "        .end();",
                "  }",
                "}"));

        assertTrue(result.success, result.diagnostics);
    }

    @Test
    void childrenShouldRejectResolverFromAnotherObjectTypeAtCompileTime() throws IOException {
        CompilationResult result = compile("InvalidChildrenRelationDefinition", source(
                "public final class InvalidChildrenRelationDefinition {",
                "  static final class Order extends TransferRecord {}",
                "  static final class OrderItem extends TransferRecord {}",
                "  static final class Customer extends TransferRecord {}",
                "  static void define() {",
                "    TransferObjectDefinition<Order> order = TransferObjectDefinition.of(\"order\", \"T_ORDER\", Order.class);",
                "    TransferObjectDefinition<OrderItem> item = TransferObjectDefinition.of(\"item\", \"T_ORDER_ITEM\", OrderItem.class);",
                "    TransferObjectRelation.relation(order)",
                "        .children(item, Customer::getId, \"ORDER_ID\");",
                "  }",
                "}"));

        assertFalse(result.success, "其他对象类型的方法引用不应绑定到当前父节点：" + result.diagnostics);
        assertTrue(result.hasErrorAtLine(11), "错误应定位在 children 方法引用：" + result.diagnostics);
    }

    @Test
    void recursiveShouldRejectResolverFromAnotherObjectTypeAtCompileTime() throws IOException {
        CompilationResult result = compile("InvalidRecursiveRelationDefinition", source(
                "public final class InvalidRecursiveRelationDefinition {",
                "  static final class Root extends TransferRecord {}",
                "  static final class Child extends TransferRecord {}",
                "  static final class Sibling extends TransferRecord {}",
                "  static void define() {",
                "    TransferObjectDefinition<Root> root = TransferObjectDefinition.of(\"root\", \"T_ROOT\", Root.class);",
                "    TransferObjectDefinition<Child> child = TransferObjectDefinition.of(\"child\", \"T_CHILD\", Child.class);",
                "    TransferObjectRelation.relation(root)",
                "        .children(child, Root::getId, \"ROOT_ID\")",
                "        .recursive(root, Sibling::getId, \"ID\");",
                "  }",
                "}"));

        assertFalse(result.success, "其他对象类型的方法引用不应绑定到当前递归节点：" + result.diagnostics);
        assertTrue(result.hasErrorAtLine(12), "错误应定位在 recursive 方法引用：" + result.diagnostics);
    }

    private CompilationResult compile(String className, String source) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "编译期契约测试必须运行在 JDK 中");
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<JavaFileObject>();
        StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null);
        try {
            JavaFileObject sourceFile = new SourceFile(className, source);
            boolean success = compiler.getTask(null, fileManager, diagnostics,
                    Arrays.asList("-proc:none", "-classpath", System.getProperty("java.class.path"),
                            "-d", compilationOutput.toString()),
                    null, Arrays.asList(sourceFile)).call();
            return new CompilationResult(success, formatDiagnostics(diagnostics), errorLines(diagnostics));
        } finally {
            fileManager.close();
        }
    }

    private String source(String... body) {
        StringBuilder source = new StringBuilder();
        source.append("package io.kkcoca.transfer.definition.generated;\n");
        source.append("import io.kkcoca.transfer.definition.*;\n");
        for (String line : body) {
            source.append(line).append('\n');
        }
        return source.toString();
    }

    private String formatDiagnostics(DiagnosticCollector<JavaFileObject> diagnostics) {
        StringBuilder result = new StringBuilder();
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            result.append(diagnostic.getKind()).append(" line ")
                    .append(diagnostic.getLineNumber()).append(": ")
                    .append(diagnostic.getMessage(Locale.ROOT)).append('\n');
        }
        return result.toString();
    }

    private List<Long> errorLines(DiagnosticCollector<JavaFileObject> diagnostics) {
        List<Long> result = new ArrayList<Long>();
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                result.add(diagnostic.getLineNumber());
            }
        }
        return result;
    }

    private static final class SourceFile extends SimpleJavaFileObject {

        private final String source;

        private SourceFile(String className, String source) {
            super(URI.create("string:///" + className + Kind.SOURCE.extension), Kind.SOURCE);
            this.source = source;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
        }
    }

    private static final class CompilationResult {

        private final boolean success;
        private final String diagnostics;
        private final List<Long> errorLines;

        private CompilationResult(boolean success, String diagnostics, List<Long> errorLines) {
            this.success = success;
            this.diagnostics = diagnostics;
            this.errorLines = errorLines;
        }

        private boolean hasErrorAtLine(long lineNumber) {
            return errorLines.contains(lineNumber);
        }
    }
}
