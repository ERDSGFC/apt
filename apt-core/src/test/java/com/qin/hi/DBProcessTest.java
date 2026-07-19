package com.qin.hi;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DBProcess 注解处理器单元测试。
 *
 * 编译基础设施已抽到 {@link CompilationHelper}，
 * 这里只关注：给定什么源码 → 期望什么输出。
 */
class DBProcessTest {

    /** 普通 class + 全参构造器 → 生成正确的 Factory */
    @Test
    @DisplayName("@DbResult 标注的普通 class → 生成对应 Factory")
    void testGenerateFactoryForClass() throws Exception {
        Map<String, String> generated = CompilationHelper.compile("test.User", """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public class User {
                private Long id;
                private String name;
                public User(Long id, String name) { this.id = id; this.name = name; }
                public Long getId() { return id; }
                public String getName() { return name; }
            }
            """, new DBProcess());

        assertTrue(generated.containsKey("test.UserFactory"),
                "应生成 test.UserFactory，实际生成: " + generated.keySet());

        String source = generated.get("test.UserFactory");
        System.out.println("=== UserFactory ===\n" + source);

        assertTrue(source.contains("implements ProcessHandler<User>") ||
                   source.contains("implements com.qin.hi.ProcessHandler<test.User>"));
        assertTrue(source.contains("public Object create(Object... args)"));
        assertTrue(source.contains("(java.lang.Long) args[0]"));
        assertTrue(source.contains("(java.lang.String) args[1]"));
    }

    /** Record 类型也能正常处理 */
    @Test
    @DisplayName("@DbResult 标注 Record → 正常生成")
    void testGenerateFactoryForRecord() throws Exception {
        Map<String, String> generated = CompilationHelper.compile("test.Point", """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public record Point(int x, int y) {}
            """, new DBProcess());

        assertTrue(generated.containsKey("test.PointFactory"),
                "应生成 test.PointFactory，实际生成: " + generated.keySet());

        String source = generated.get("test.PointFactory");
        System.out.println("=== PointFactory ===\n" + source);
        assertTrue(source.contains("implements ProcessHandler<Point>") ||
                   source.contains("implements com.qin.hi.ProcessHandler<test.Point>"));
    }

    /** 无显式构造器的类 → javac 生成默认无参构造，参数数 = 0 */
    @Test
    @DisplayName("无显式构造器的类 → 用默认无参构造生成")
    void testNoConstructorClass() throws Exception {
        Map<String, String> generated = CompilationHelper.compile("test.Empty", """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public class Empty {}
            """, new DBProcess());

        assertTrue(generated.containsKey("test.EmptyFactory"));
        String source = generated.get("test.EmptyFactory");
        System.out.println("=== EmptyFactory ===\n" + source);
        assertTrue(source.contains("return new Empty()"));
    }

    /** 未标注 @DbResult → 不生成任何文件 */
    @Test
    @DisplayName("未标注 @DbResult → 不生成 Factory")
    void testNoAnnotation() throws Exception {
        Map<String, String> generated = CompilationHelper.compile("test.Plain", """
            package test;
            public class Plain {}
            """, new DBProcess());

        assertFalse(generated.containsKey("test.PlainFactory"),
                "未标注的类不应生成 Factory");
    }

    /** 多个构造器 → 选参数最多的那个 */
    @Test
    @DisplayName("多构造器 → 选参数最多的")
    void testMultipleConstructors() throws Exception {
        Map<String, String> generated = CompilationHelper.compile("test.MultiCtor", """
            package test;
            import com.qin.hi.annotations.DbResult;

            @DbResult
            public class MultiCtor {
                private int a;
                private String b;
                private double c;

                public MultiCtor(int a) { this(a, "", 0); }
                public MultiCtor(int a, String b, double c) {
                    this.a = a; this.b = b; this.c = c;
                }
            }
            """, new DBProcess());

        assertTrue(generated.containsKey("test.MultiCtorFactory"));

        String source = generated.get("test.MultiCtorFactory");
        System.out.println("=== MultiCtorFactory ===\n" + source);

        // 最长构造器 3 个参数
        assertTrue(source.contains("args[2]"), "应包含第三个参数");
        assertFalse(source.contains("args[3]"), "不应有第四个参数");
    }
}