package com.qin.hi;

import javax.annotation.processing.Processor;
import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 通用编译工具 —— 在内存中编译源码、运行注解处理器、捕获生成文件。
 *
 * 不依赖任何特定处理器，适用于任何 {@link Processor} 的单元测试。
 *
 * <pre>{@code
 *   // 简单用法（classpath 取当前 JVM 运行时）
 *   Map<String, String> result = CompilationHelper.compile(
 *       "test.User", sourceCode, new DBProcess());
 *
 *   // 指定 classpath
 *   Map<String, String> result = CompilationHelper.compile(
 *       "test.User", sourceCode, List.of("lib/a.jar", "target/classes"), new DBProcess());
 * }</pre>
 */
public final class CompilationHelper {

    private CompilationHelper() {}

    /** 默认 .class 输出目录 */
    private static final Path DEFAULT_CLASS_OUTPUT = Path.of("target/apt-test-classes");

    // ============================================================
    // 公开 API（重载链）
    // ============================================================

    /**
     * 编译源码并运行处理器，classpath 自动取当前 JVM 运行时。
     *
     * @param className  全限定类名，如 "test.User"
     * @param sourceCode 源码文本
     * @param processors 要运行的注解处理器（至少一个）
     */
    public static Map<String, String> compile(String className, String sourceCode,
                                               Processor... processors) throws IOException {
        return compile(className, sourceCode, runtimeClasspath(), processors);
    }

    /**
     * 编译源码并运行处理器，指定 classpath。
     *
     * @param className  全限定类名
     * @param sourceCode 源码文本
     * @param classpath  编译所需的 classpath 列表（jar 或目录）
     * @param processors 要运行的注解处理器（至少一个）
     */
    public static Map<String, String> compile(String className, String sourceCode,
                                               List<String> classpath,
                                               Processor... processors) throws IOException {
        return compile(className, sourceCode, classpath, DEFAULT_CLASS_OUTPUT, processors);
    }

    /**
     * 完整参数版本。
     *
     * @param className   全限定类名
     * @param sourceCode  源码文本
     * @param classpath   编译 classpath
     * @param classOutput .class 输出目录
     * @param processors  注解处理器
     */
    public static Map<String, String> compile(String className, String sourceCode,
                                               List<String> classpath, Path classOutput,
                                               Processor... processors) throws IOException {
        Objects.requireNonNull(processors, "至少需要一个注解处理器");
        if (processors.length == 0) {
            throw new IllegalArgumentException("至少需要一个注解处理器");
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("无法获取系统 JavaCompiler，请使用 JDK 而非 JRE 运行测试");
        }

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        try (StandardJavaFileManager fileManager =
                     compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {

            // 指定 .class 输出目录
            Files.createDirectories(classOutput);
            fileManager.setLocation(StandardLocation.CLASS_OUTPUT, List.of(classOutput.toFile()));

            // 装饰：拦截生成的 .java 文件
            GeneratedFileManager gfm = new GeneratedFileManager(fileManager);

            // 虚拟源文件
            String simpleName = className.substring(className.lastIndexOf('.') + 1);
            JavaFileObject sourceFile =
                    SimpleJavaFileObject.forSource(URI.create(simpleName + ".java"), sourceCode);

            List<String> options = buildOptions(classpath);

            JavaCompiler.CompilationTask task = compiler.getTask(
                    null, gfm, diagnostics, options, null, List.of(sourceFile));
            task.setProcessors(Arrays.asList(processors));

            boolean success = task.call();
            printDiagnostics(diagnostics, success);

            return gfm.generatedSources;
        }
    }

    // ============================================================
    // 从 .java 文件编译
    // ============================================================

    /**
     * 编译磁盘上的 .java 文件，返回内存中捕获的生成 .java 文件。
     * classpath 自动取当前 JVM 运行时。
     *
     * @param javaFile   磁盘上的 .java 源文件
     * @param processors 注解处理器
     * @return 全限定类名 → 生成源文件内容
     */
    public static Map<String, String> compileFile(Path javaFile,
                                                   Processor... processors) throws IOException {
        return compileFile(javaFile, runtimeClasspath(), processors);
    }

    /**
     * 编译磁盘上的 .java 文件，返回内存中捕获的生成 .java 文件。
     *
     * @param javaFile   磁盘上的 .java 源文件
     * @param classpath  编译 classpath
     * @param processors 注解处理器
     * @return 全限定类名 → 生成源文件内容
     */
    public static Map<String, String> compileFile(Path javaFile,
                                                   List<String> classpath,
                                                   Processor... processors) throws IOException {
        Objects.requireNonNull(processors, "至少需要一个注解处理器");
        if (processors.length == 0) throw new IllegalArgumentException("至少需要一个注解处理器");

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("请使用 JDK 而非 JRE 运行测试");

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        try (StandardJavaFileManager fm =
                     compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {

            Files.createDirectories(DEFAULT_CLASS_OUTPUT);
            fm.setLocation(StandardLocation.CLASS_OUTPUT, List.of(DEFAULT_CLASS_OUTPUT.toFile()));

            // 装饰：拦截生成的 .java 文件到内存
            GeneratedFileManager gfm = new GeneratedFileManager(fm);

            // 从磁盘读取 .java 文件（而非字符串）
            Iterable<? extends JavaFileObject> sourceFiles = fm.getJavaFileObjects(javaFile);

            List<String> options = buildOptions(classpath);

            JavaCompiler.CompilationTask task = compiler.getTask(
                    null, gfm, diagnostics, options, null, sourceFiles);
            task.setProcessors(Arrays.asList(processors));

            boolean success = task.call();
            printDiagnostics(diagnostics, success);

            return gfm.generatedSources;
        }
    }

    /**
     * 编译磁盘上的 .java 文件，并将生成的 .java 文件输出到指定目录。
     * classpath 自动取当前 JVM 运行时。
     *
     * <pre>{@code
     *   // 编译 User.java，生成文件落到 target/generated/
     *   CompilationHelper.compileFile(
     *       Path.of("src/main/java/com/example/User.java"),
     *       Path.of("target/generated"),
     *       new DBProcess());
     * }</pre>
     *
     * @param javaFile     磁盘上的 .java 源文件
     * @param sourceOutput 生成的 .java 文件输出目录
     * @param processors   注解处理器
     */
    public static void compileFile(Path javaFile, Path sourceOutput,
                                    Processor... processors) throws IOException {
        compileFile(javaFile, sourceOutput, runtimeClasspath(), processors);
    }

    /**
     * 编译磁盘上的 .java 文件，并将生成的 .java 文件输出到指定目录。
     *
     * @param javaFile     磁盘上的 .java 源文件
     * @param sourceOutput 生成的 .java 文件输出目录
     * @param classpath    编译 classpath
     * @param processors   注解处理器
     */
    public static void compileFile(Path javaFile, Path sourceOutput,
                                    List<String> classpath,
                                    Processor... processors) throws IOException {
        Objects.requireNonNull(processors, "至少需要一个注解处理器");
        if (processors.length == 0) throw new IllegalArgumentException("至少需要一个注解处理器");

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("请使用 JDK 而非 JRE 运行测试");

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        try (StandardJavaFileManager fm =
                     compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {

            Files.createDirectories(DEFAULT_CLASS_OUTPUT);
            fm.setLocation(StandardLocation.CLASS_OUTPUT, List.of(DEFAULT_CLASS_OUTPUT.toFile()));

            // ★ 关键：指定生成源文件的输出目录 → 落到磁盘
            Files.createDirectories(sourceOutput);
            fm.setLocation(StandardLocation.SOURCE_OUTPUT, List.of(sourceOutput.toFile()));

            Iterable<? extends JavaFileObject> sourceFiles = fm.getJavaFileObjects(javaFile);

            List<String> options = buildOptions(classpath);

            JavaCompiler.CompilationTask task = compiler.getTask(
                    null, fm, diagnostics, options, null, sourceFiles);
            task.setProcessors(Arrays.asList(processors));

            boolean success = task.call();
            printDiagnostics(diagnostics, success);
        }
    }

    // ============================================================
    // 内部工具
    // ============================================================

    private static List<String> buildOptions(List<String> classpath) {
        String release = System.getProperty("java.specification.version", "25");
        List<String> options = new ArrayList<>();
        options.add("--release");
        options.add(release);
        if (!classpath.isEmpty()) {
            options.add("-classpath");
            options.add(String.join(File.pathSeparator, classpath));
        }
        return options;
    }

    private static void printDiagnostics(DiagnosticCollector<JavaFileObject> diagnostics,
                                          boolean success) {
        diagnostics.getDiagnostics().forEach(d ->
                System.out.println("  [编译诊断] " + d.getKind() + ": " + d.getMessage(null)));
        if (!success) {
            System.out.println("编译失败 (可能是故意测试边界情况，继续收集生成的源文件)");
        }
    }

    // ============================================================
    // classpath
    // ============================================================

    /** 取当前 JVM 运行时 classpath，Maven Surefire 下已包含所有 test 依赖 */
    private static List<String> runtimeClasspath() {
        return List.of(System.getProperty("java.class.path").split(File.pathSeparator));
    }

    // ============================================================
    // GeneratedFileManager
    // ============================================================

    /**
     * 装饰 StandardJavaFileManager，拦截 SOURCE 输出存入内存。
     */
    static class GeneratedFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {

        final Map<String, String> generatedSources = new LinkedHashMap<>();

        GeneratedFileManager(StandardJavaFileManager fileManager) {
            super(fileManager);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(
                Location location, String className,
                JavaFileObject.Kind kind, FileObject sibling) throws IOException {
            if (kind == JavaFileObject.Kind.SOURCE) {
                return new GeneratedSource(className);
            }
            return super.getJavaFileForOutput(location, className, kind, sibling);
        }

        class GeneratedSource extends SimpleJavaFileObject {
            private final ByteArrayOutputStream baos = new ByteArrayOutputStream();

            GeneratedSource(String className) {
                super(URI.create("generated:///" + className.replace('.', '/') + ".java"),
                      Kind.SOURCE);
            }

            @Override
            public OutputStream openOutputStream() { return baos; }

            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                String content = baos.toString(StandardCharsets.UTF_8);
                generatedSources.put(qualifiedName(), content);
                return content;
            }

            private String qualifiedName() {
                return uri.getPath().replace("/", ".").replace(".java", "").replaceAll("^\\.+", "");
            }
        }
    }
}