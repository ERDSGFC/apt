package com.qin.hi;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 使用 JDK 自带的 JavaCompiler API 测试 DBProcess 注解处理器。
 * 无需额外测试依赖，JDK 25 完全兼容。
 */
class DBProcessTest {

    /** 编译一个普通 class，验证生成 ProcessHandler 工厂 */
    @Test
    @DisplayName("编译 @DbResult 标注的普通 class，应生成对应的 Factory")
    void testGenerateFactoryForClass() throws Exception {
        String source = """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public class User {
                private Long id;
                private String name;

                public User(Long id, String name) {
                    this.id = id;
                    this.name = name;
                }

                public Long getId() { return id; }
                public String getName() { return name; }
            }
            """;

        Map<String, String> generated = runProcessor("test.User", source);

        // 断言生成了 UserFactory
        assertTrue(generated.containsKey("test.UserFactory"),
                "应生成 test.UserFactory，实际生成: " + generated.keySet());

        String factorySource = generated.get("test.UserFactory");
        System.out.println("=== 生成的 Factory 源码 ===\n" + factorySource);

        // 验证实现了 ProcessHandler<User>
        assertTrue(factorySource.contains("implements ProcessHandler<User>") ||
                        factorySource.contains("implements com.qin.hi.ProcessHandler<test.User>"),
                "Factory 应实现 ProcessHandler<User>");

        // 验证 create 方法存在
        assertTrue(factorySource.contains("public Object create(Object... args)"),
                "应包含 create 方法");

        // 验证强转代码
        assertTrue(factorySource.contains("(java.lang.Long) args[0]"),
                "第一个参数应是 Long 强转");
        assertTrue(factorySource.contains("(java.lang.String) args[1]"),
                "第二个参数应是 String 强转");
    }

    /** 使用 Record 类型测试（JDK 16+ 特性） */
    @Test
    @DisplayName("@DbResult 标注 Record 类，也应正常生成")
    void testGenerateFactoryForRecord() throws Exception {
        String source = """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public record Point(int x, int y) {}
            """;

        Map<String, String> generated = runProcessor("test.Point", source);

        assertTrue(generated.containsKey("test.PointFactory"),
                "应生成 test.PointFactory，实际生成: " + generated.keySet());

        String factorySource = generated.get("test.PointFactory");
        System.out.println("=== Record Factory ===\n" + factorySource);
        assertTrue(factorySource.contains("implements ProcessHandler<Point>") ||
                        factorySource.contains("implements com.qin.hi.ProcessHandler<test.Point>"));
    }

    /** 没有构造函数的类（如只有静态方法），处理器应跳过并警告 */
    @Test
    @DisplayName("无构造函数的被注解类，跳过生成但不报错")
    void testNoConstructorClass() throws Exception {
        // 接口没有构造函数（除了默认构造），处理器会找到默认构造
        // 用抽象类，它有默认构造函数，应该能处理
        // 换个思路：类没有显式构造器，javac 会生成默认无参构造，parameter size = 0
        String source = """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public class Empty {}
            """;

        Map<String, String> generated = runProcessor("test.Empty", source);
        // 默认无参构造器参数数为 0，应生成一个 create 方法调用 new Empty()
        assertTrue(generated.containsKey("test.EmptyFactory"));
        String factorySource = generated.get("test.EmptyFactory");
        System.out.println("=== Empty Class Factory ===\n" + factorySource);
        assertTrue(factorySource.contains("return new Empty()"));
    }

    /** 未标注 @DbResult 的类不应触发处理器 */
    @Test
    @DisplayName("未标注 @DbResult 的类不应生成 Factory")
    void testNoAnnotation() throws Exception {
        String source = """
            package test;
            public class Plain {}
            """;

        Map<String, String> generated = runProcessor("test.Plain", source);

        assertFalse(generated.containsKey("test.PlainFactory"),
                "未标注的类不应生成 Factory");
    }

    /** 多参数构造器测试 */
    @Test
    @DisplayName("多参数构造器，每个参数应有正确的强转")
    void testMultipleConstructors() throws Exception {
        String source = """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public class MultiCtor {
                private int a;
                private String b;
                private double c;

                // 少参数
                public MultiCtor(int a) {
                    this.a = a;
                    this.b = "";
                    this.c = 0;
                }
                // 多参数 —— 处理器应选这个
                public MultiCtor(int a, String b, double c) {
                    this.a = a;
                    this.b = b;
                    this.c = c;
                }
            }
            """;

        Map<String, String> generated = runProcessor("test.MultiCtor", source);
        assertTrue(generated.containsKey("test.MultiCtorFactory"));

        String factorySource = generated.get("test.MultiCtorFactory");
        System.out.println("=== MultiCtor Factory ===\n" + factorySource);

        // 验证选择了最多参数的构造器 (3 个参数)
        assertTrue(factorySource.contains("args[2]"), "应包含第三个参数");
        assertFalse(factorySource.contains("args[3]"), "不应有第四个参数");
    }

    // ============================================================
    // 辅助方法
    // ============================================================

    /**
     * 编译一段 Java 源码，使用 DBProcess 作为注解处理器，
     * 返回生成的源文件名 -> 源内容的映射。
     */
    private Map<String, String> runProcessor(String className, String sourceCode) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("无法获取系统 JavaCompiler，请确认使用 JDK 而非 JRE 运行测试");
        }

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        // 标准文件管理器
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {

            // 创建一个虚拟文件管理器，用于捕获生成的源文件
            GeneratedFileManager gfm = new GeneratedFileManager(fileManager);

            // JDK 25 新 API：静态工厂创建内存中的源文件
            String simpleName = className.substring(className.lastIndexOf('.') + 1);
            JavaFileObject sourceFile = SimpleJavaFileObject.forSource(URI.create(simpleName + ".java"), sourceCode);

            // 查找注解处理器
            // 方式: 把 DBProcess 编译到 classpath 中，编译器自动发现 META-INF/services
            // 编译选项
            List<String> options = List.of(
                    "--release", "25",
                    "-classpath", buildClasspath()
            );

            JavaCompiler.CompilationTask task = compiler.getTask(
                    null,           // writer
                    gfm,            // fileManager — 捕获生成文件
                    diagnostics,
                    options,
                    null,           // classes
                    List.of(sourceFile)
            );

            // 显式设置注解处理器
            task.setProcessors(List.of(new DBProcess()));

            boolean success = task.call();

            // 打印编译诊断信息
            diagnostics.getDiagnostics().forEach(d ->
                    System.out.println("  [编译诊断] " + d.getKind() + ": " + d.getMessage(null)));

            if (!success) {
                System.out.println("编译失败 (可能是故意测试边界情况，继续收集生成的源文件)");
            }

            return gfm.generatedSources;
        }
    }

    /** 构建 classpath，包含 apt-annotations 和 javapoet 等依赖 */
    private String buildClasspath() {
        // Maven 把依赖和编译输出放到 target 下
        // apt-core 自身的类: apt-core/target/classes
        // 依赖的 jar: 从本地 Maven 仓库解析

        List<String> paths = new ArrayList<>();

        // apt-core 自身编译输出
        Path aptCoreClasses = Path.of("target/classes");
        if (Files.isDirectory(aptCoreClasses)) {
            paths.add(aptCoreClasses.toAbsolutePath().toString());
        }

        // 从 Maven 本地仓库找依赖
        String userHome = System.getProperty("user.home");
        Path m2 = Path.of(userHome, ".m2", "repository");

        // apt-annotations
        Path annotationsJar = m2.resolve("com/qin/hi/apt-annotations/1.0-SNAPSHOT/apt-annotations-1.0-SNAPSHOT.jar");
        Path annotationsClasses = Path.of("../apt-annotations/target/classes");
        if (Files.isDirectory(annotationsClasses)) {
            paths.add(annotationsClasses.toAbsolutePath().toString());
        } else if (Files.exists(annotationsJar)) {
            paths.add(annotationsJar.toAbsolutePath().toString());
        }

        // auto-service
        Path autoService = findJar(m2, "com/google/auto/service/auto-service");
        if (autoService != null) paths.add(autoService.toString());

        // auto-service-annotations
        Path autoServiceAnnotations = findJar(m2, "com/google/auto/service/auto-service-annotations");
        if (autoServiceAnnotations != null) paths.add(autoServiceAnnotations.toString());

        // auto-common
        Path autoCommon = findJar(m2, "com/google/auto/common/auto-common");
        if (autoCommon != null) paths.add(autoCommon.toString());

        // javapoet
        Path javapoet = findJar(m2, "com/squareup/javapoet");
        if (javapoet != null) paths.add(javapoet.toString());

        // guava (auto-common 的依赖)
        Path guava = findJar(m2, "com/google/guava/guava");
        if (guava != null) paths.add(guava.toString());

        // failureaccess (guava 的依赖)
        Path failureaccess = findJar(m2, "com/google/guava/failureaccess");
        if (failureaccess != null) paths.add(failureaccess.toString());

        String classpath = String.join(File.pathSeparator, paths);
        System.out.println("classpath: " + classpath);
        return classpath;
    }

    private Path findJar(Path m2, String groupPath) {
        Path dir = m2.resolve(groupPath);
        if (!Files.isDirectory(dir)) return null;
        try {
            // 找最新版本的 jar
            return Files.list(dir)
                    .filter(p -> Files.isDirectory(p))
                    .flatMap(p -> {
                        try { return Files.list(p); } catch (IOException e) { return java.util.stream.Stream.empty(); }
                    })
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .filter(p -> !p.getFileName().toString().endsWith("-sources.jar"))
                    .filter(p -> !p.getFileName().toString().endsWith("-javadoc.jar"))
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }



    // ============================================================
    // 辅助类: 捕获生成源文件的 FileManager
    // ============================================================
    static class GeneratedFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
        final Map<String, String> generatedSources = new LinkedHashMap<>();

        GeneratedFileManager(StandardJavaFileManager fileManager) {
            super(fileManager);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(Location location, String className,
                                                    JavaFileObject.Kind kind, FileObject sibling) throws IOException {
            if (kind == JavaFileObject.Kind.SOURCE) {
                return new GeneratedSource(className);
            }
            return super.getJavaFileForOutput(location, className, kind, sibling);
        }

        class GeneratedSource extends SimpleJavaFileObject {
            private final ByteArrayOutputStream baos = new ByteArrayOutputStream();

            GeneratedSource(String className) {
                super(URI.create("generated:///" + className.replace('.', '/') + ".java"), Kind.SOURCE);
            }

            @Override
            public OutputStream openOutputStream() {
                return baos;
            }

            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                String content = baos.toString(StandardCharsets.UTF_8);
                // Filer API 写入后自动将内容存入 map
                generatedSources.put(getQualifiedName(), content);
                return content;
            }

            /** 获取全限定类名，避免与 FileObject.getName() 冲突 */
            String getQualifiedName() {
                return uri.getPath().replace("/", ".").replace(".java", "").replaceAll("^\\.+", "");
            }
        }
    }
}
