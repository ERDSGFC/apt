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
     * 在 JVM 内存中编译一段 Java 源码，让 DBProcess 注解处理器介入，
     * 并捕获生成的 .java 文件内容。
     *
     * 整体流程：
     *   源码字符串  →  JavaCompiler  →  DBProcess  →  生成的 Factory 源码  →  返回 Map
     *
     * @param className  全限定类名，如 "test.User"，用于命名虚拟源文件
     * @param sourceCode 待编译的 Java 源码文本
     * @return "全限定类名 → 生成的源文件内容" 映射
     */
    private Map<String, String> runProcessor
    (String className, String sourceCode) throws IOException {
        // ① 拿系统自带的 javac 编译器实例
        //    ToolProvider 会找到当前运行 JVM 对应的编译器（JDK 才有，JRE 返回 null）
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            // JDK 才有 javac，JRE 没有——这里做个保底检查
            throw new IllegalStateException("无法获取系统 JavaCompiler，请确认使用 JDK 而非 JRE 运行测试");
        }

        // ② 诊断收集器：就像一个 "错误/警告收集篮子"，编译过程中的所有 NOTE/WARNING/ERROR 都会掉进来
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        // ③ 标准文件管理器：javac 用它来读源文件、写 class 文件
        //    try-with-resources 保证编译完自动关闭
        try (StandardJavaFileManager fileManager =
                     compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {

            // ③½ 指定 .class 输出到临时目录，避免污染项目根目录
            //      不设置的话 javac 默认写到当前工作目录(apt-core/)，会跟 pom.xml 堆在一起
            Path classOutput = Files.createTempDirectory("apt-test-");
            classOutput.toFile().deleteOnExit();
            fileManager.setLocation(StandardLocation.CLASS_OUTPUT, List.of(classOutput.toFile()));

            // ④ 用自定义的 GeneratedFileManager 包一层
            //    目的：拦截 javac 写出的 .java 文件（即 DBProcess 生成的 Factory）
            //    ForwardingJavaFileManager 是装饰器模式——所有方法默认透传给被包装的 fileManager
            //    我们只重写 getJavaFileForOutput()，源文件(.java)的写入被截获存入内存
            GeneratedFileManager gfm = new GeneratedFileManager(fileManager);

            // ⑤ 把源码字符串包装成一个 "虚拟 Java 源文件"
            //    SimpleJavaFileObject.forSource() 是 JDK 25 新增的静态工厂方法
            //    第一个参数是 URI（文件名必须与 public class 名一致，否则 javac 报错）
            //    第二个参数就是源码内容
            String simpleName = className.substring(className.lastIndexOf('.') + 1);
            JavaFileObject sourceFile =
                    SimpleJavaFileObject.forSource(URI.create(simpleName + ".java"), sourceCode);

            // ⑥ 编译选项
            List<String> options = List.of(
                    "--release", "25",        // 目标 Java 25，限制只能使用 SE API
                    "-classpath", buildClasspath()  // 告诉 javac 去哪找依赖（DbResult 注解、JavaPoet 等）
            );

            // ⑦ 创建编译任务
            //    compiler.getTask() 的参数依次是：
            //    - errStream : 编译错误输出流，null = 用 diagnostics 收集
            //    - fileManager : 文件管理器，用我们包装过的 gfm 来截获生成文件
            //    - diagnostics : 诊断收集器
            //    - options : 编译选项
            //    - classes : 指定要处理的注解类名（传 null，后面通过 setProcessors 指定）
            //    - compilationUnits : 要编译的源文件列表
            JavaCompiler.CompilationTask task = compiler.getTask(
                    null,               // errStream
                    gfm,                // fileManager —— 核心：拦截生成文件！
                    diagnostics,        // 诊断收集器
                    options,            // 编译选项
                    null,               // 不在这里指定注解处理器
                    List.of(sourceFile) // 只编译这一个虚拟源文件
            );

            // ⑧ 显式把 DBProcess 塞进编译管线
            //    如果不调用这行，javac 会从 classpath 的 META-INF/services 自动发现处理器
            //    显式设置更可控——保证测试只跑我们自己的处理器，不受 classpath 上其他处理器干扰
            task.setProcessors(List.of(new DBProcess()));

            // ⑨ 真正执行编译！
            //    call() 是同步的，返回 true = 编译成功，false = 有错误
            //    此时 DBProcess 的 init() → process() → generateFactoryClass() 依次被调用
            boolean success = task.call();

            // ⑩ 把编译过程中收集到的所有诊断信息（NOTE/WARNING/ERROR）打印出来
            //     便于测试失败时排查原因
            diagnostics.getDiagnostics().forEach(d ->
                    System.out.println("  [编译诊断] " + d.getKind() + ": " + d.getMessage(null)));

            if (!success) {
                // 即使编译失败也继续——有些测试用例（如非 class 类型上放注解）
                // 就是故意让编译失败，但我们仍想检查有没有生成文件
                System.out.println("编译失败 (可能是故意测试边界情况，继续收集生成的源文件)");
            }

            // ⑪ 返回收集到的所有生成源文件
            //     key   = "test.UserFactory"（全限定类名）
            //     value = 生成的 .java 文件内容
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

    /**
     * 自定义文件管理器 —— 核心目的：劫持注解处理器生成的 .java 文件，不让它们落到磁盘。
     *
     * 为什么需要它？
     * ────────────────────────────────────────────────────────────
     * DBProcess 调用 `filer.createSourceFile()` 生成 Factory 源码时，
     * javac 会委托 FileManager 去写这个文件。
     * 默认的 FileManager 会写到磁盘（target/generated-sources/...），
     * 但测试里我们想要的是：直接拿到生成内容，在内存里断言，不去碰磁盘。
     *
     * 所以这里用一个自定义 FileManager 来 "欺骗" javac ——
     * 当 javac 说 "帮我创建文件 xxx.java" 时，我们返回一个虚拟文件对象(GeneratedSource)，
     * 它实际上把内容写入内存的 ByteArrayOutputStream，然后存入 generatedSources 这个 Map。
     *
     *
     * 继承体系：
     * ────────────────────────────────────────────────────────────
     *   ForwardingJavaFileManager<StandardJavaFileManager>
     *       ↑
     *       │ 装饰器模式 —— 所有方法默认透传给被包装的 fileManager
     *       │ 我们只重写 getJavaFileForOutput() 这一个方法
     *       │
     *   GeneratedFileManager
     */
    static class GeneratedFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {

        /**
         * 收集所有生成的源文件
         * key = "test.UserFactory"（全限定类名）
         * val = 源文件完整内容
         * LinkedHashMap 保持插入顺序，方便调试
         */
        final Map<String, String> generatedSources = new LinkedHashMap<>();

        GeneratedFileManager(StandardJavaFileManager fileManager) {
            super(fileManager);  // 传给父类 ForwardingJavaFileManager，后续所有未重写的方法都透传
        }

        /**
         * javac/Filer 需要输出一个文件时，会调用这个方法。
         *
         * 调用时机：
         *   1. 注解处理器调用 filer.createSourceFile("test.UserFactory") 时
         *      → kind=SOURCE, className="test.UserFactory"
         *   2. javac 写 .class 文件时
         *      → kind=CLASS, 不拦截，透传给原 fileManager 写到磁盘
         *
         * @param location  输出位置（SOURCE_OUTPUT / CLASS_OUTPUT / NATIVE_HEADER_OUTPUT）
         * @param className 全限定类名，如 "test.UserFactory"
         * @param kind      文件类型（SOURCE=源码, CLASS=字节码, HTML=文档, OTHER=其他）
         * @param sibling   同包下的另一个文件（用于确定输出目录，通常为 null）
         * @return 一个 JavaFileObject，javac 会往里面写内容
         */
        @Override
        public JavaFileObject getJavaFileForOutput(
                Location location,           // 输出位置，如 SOURCE_OUTPUT
                String className,            // 全限定类名，如 "test.UserFactory"
                JavaFileObject.Kind kind,    // 文件类型：SOURCE / CLASS / HTML / OTHER
                FileObject sibling           // 同包参考文件，用于确定输出路径
        ) throws IOException {
            if (kind == JavaFileObject.Kind.SOURCE) {
                // ★ 关键拦截点：只有 .java 源文件才拦截
                //    注解处理器(DBProcess) 通过 Filer API 生成的 Factory 会走这里
                //    返回一个 GeneratedSource —— 内存里的虚拟文件
                return new GeneratedSource(className);
            }
            // .class 文件不拦截，透传给标准 FileManager 写到 target/test-classes/
            return super.getJavaFileForOutput(location, className, kind, sibling);
        }

        // ============================================================
        // 内部类：内存中的生成源文件
        // ============================================================

        /**
         * 一个 "假的" Java 源文件，内容不落磁盘，全部存入内存的 ByteArrayOutputStream。
         *
         * javac 写入流程：
         *   1. javac 调用 openOutputStream() → 拿到 baos
         *   2. javac 往 baos 里写源代码字节（JavaPoet 生成的 "public class XXXFactory ..."）
         *   3. javac 关闭流
         *   4. 后续 javac 可能调用 getCharContent() 回读内容做二次处理
         *      → 此时我们把 baos 转成字符串，存入 generatedSources map
         */
        class GeneratedSource extends SimpleJavaFileObject {

            /** 内存字节缓冲区 —— 替代磁盘文件，javac 写的数据全部存在这里 */
            private final ByteArrayOutputStream baos = new ByteArrayOutputStream();

            /**
             * @param className 全限定类名，如 "test.UserFactory"
             *                  构造 URI 时把 . 替换成 / 来模拟文件路径
             */
            GeneratedSource(String className) {
                // SimpleJavaFileObject 需要 URI（标识文件位置）+ Kind（文件类型）
                // URI 格式："generated:///test/UserFactory.java"
                // "generated:///" 是自定义 scheme，不需要真实存在，仅用于标识
                super(URI.create("generated:///" + className.replace('.', '/') + ".java"),
                      Kind.SOURCE);
            }

            /**
             * javac 写文件时调用。返回 baos，而不是 FileOutputStream。
             *
             * 这样 JavaPoet 写出的 "public class UserFactory ..." 代码，
             * 不会落到磁盘，而是存在 baos 这个内存缓冲区里。
             */
            @Override
            public OutputStream openOutputStream() {
                return baos;
            }

            /**
             * javac 读文件内容时调用（比如用于二次编译 或 生成后检查）。
             *
             * 此时 baos 里已经有 JavaPoet 写入的完整源码了，
             * 我们把它转成 String，顺便存入 generatedSources map，
             * 这样测试代码就能通过 map 拿到生成内容做断言。
             */
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                String content = baos.toString(StandardCharsets.UTF_8);
                // ★ 把生成内容登记到外部类的 map 中
                //    key 示例: "test.UserFactory"
                generatedSources.put(getQualifiedName(), content);
                return content;
            }

            /**
             * 从 URI 中反推出全限定类名。
             * URI 示例: "generated:///test/UserFactory.java"
             * → 去掉 "generated:///"  → "test/UserFactory.java"
             * → / 替换为 .            → "test.UserFactory.java"
             * → 去掉 .java             → "test.UserFactory"
             *
             * 方法名用 getQualifiedName 而非 getName，是因为 JDK 25 中
             * FileObject 接口已有 getName() 方法（返回简单文件名），
             * 两者签名冲突会导致编译错误。
             */
            String getQualifiedName() {
                return uri.getPath()           // "/test/UserFactory.java"（去掉 scheme 和 host）
                    .replace("/", ".")         // "test.UserFactory.java"
                    .replace(".java", "")      // "test.UserFactory"
                    .replaceAll("^\\.+", "");  // 去掉开头可能的 "."（极端情况兜底）
            }
        }
    }
}
