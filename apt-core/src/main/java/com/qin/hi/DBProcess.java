package com.qin.hi;
import com.google.auto.service.AutoService;
import com.qin.hi.annotations.DbResult;
import com.squareup.javapoet.*;

import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.util.*;

// 1. 利用 AutoService 自动注册这个处理器到 javac 编译器中
@AutoService(Processor.class)
@SupportedAnnotationTypes("com.qin.hi.annotations.DbResult")
// 3. 支持最新的 Java 版本
@SupportedSourceVersion(SourceVersion.RELEASE_25)
public class DBProcess extends AbstractProcessor {

    private Filer filer; // 用来创建新文件的工具
    private Messager messager; // 用来在编译期打印日志的工具

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.filer = processingEnv.getFiler();
        this.messager = processingEnv.getMessager();
        messager.printMessage(Diagnostic.Kind.NOTE, "DBProcess 初始化完成");
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {

        // 调试 命令 mvnDebug clean compile -pl query -am
        // mvnDebug 等价于先设置环境变量再调 mvn：
//        MAVEN_DEBUG_OPTS="-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=8000"
//        mvn $MAVEN_DEBUG_OPTS clean compile -pl query -am
        messager.printMessage(Diagnostic.Kind.NOTE, "========== process() 开始 ==========");
        messager.printMessage(Diagnostic.Kind.NOTE, "当前轮注解: " + annotations);
        messager.printMessage(Diagnostic.Kind.NOTE, "标注的元素数: " + roundEnv.getElementsAnnotatedWith(DbResult.class).size());
        // 4. 遍历所有被打上了 @DbResult 注解的类
        for (Element element : roundEnv.getElementsAnnotatedWith(DbResult.class)) {
            messager.printMessage(Diagnostic.Kind.NOTE, "发现元素: " + element.getSimpleName() + " (类型: " + element.getKind() + ")");

            if (element.getKind() != ElementKind.RECORD && element.getKind() != ElementKind.CLASS) {
                messager.printMessage(Diagnostic.Kind.ERROR, "@DbResult 只能作用于 Class 或 Record 上", element);
                return true;
            }

            TypeElement typeElement = (TypeElement) element;
            try {
                // 5. 核心逻辑：为这个类生成对应的工厂源码
                generateFactoryClass(typeElement);
            } catch (IOException e) {
                messager.printMessage(Diagnostic.Kind.ERROR, "无法生成工厂类: " + e.getMessage(), element);
            }
        }
        messager.printMessage(Diagnostic.Kind.NOTE, "========== process() 结束 ==========");
        return true; // 返回 true 代表这些注解已经被我消费了，后面的处理器不用看了
    }

    private void generateFactoryClass(TypeElement typeElement) throws IOException {
        // 拿到目标类的包名和类名
        String packageName = processingEnv.getElementUtils().getPackageOf(typeElement).getQualifiedName().toString();
        String className = typeElement.getSimpleName().toString();
        String factoryClassName = className + "Factory";

        messager.printMessage(Diagnostic.Kind.NOTE, ">>> 开始生成: " + packageName + "." + factoryClassName);

        // 查找全参构造函数
        ExecutableElement constructor = null;
        for (Element enclosed : typeElement.getEnclosedElements()) {
            if (enclosed.getKind() == ElementKind.CONSTRUCTOR) {
                ExecutableElement currConstructor = (ExecutableElement) enclosed;
                if (constructor == null || currConstructor.getParameters().size() > constructor.getParameters().size()) {
                    constructor = currConstructor; // 拿到参数最多的那个构造函数
                }
            }
        }

        if (constructor == null) {
            messager.printMessage(Diagnostic.Kind.WARNING, "未找到构造函数，跳过: " + className);
            return;
        }

        messager.printMessage(Diagnostic.Kind.NOTE, "构造函数参数数: " + constructor.getParameters().size());

        // 6. 开始利用 JavaPoet 组装 create 方法的方法体
        // 目标效果：return new User((Long)args[0], (String)args[1], (Integer)args[2]);
        StringBuilder codeBuilder = new StringBuilder("return new " + className + "(");
        List<? extends VariableElement> parameters = constructor.getParameters();
        for (int i = 0; i < parameters.size(); i++) {
            VariableElement param = parameters.get(i);
            String paramType = param.asType().toString();
            messager.printMessage(Diagnostic.Kind.NOTE, "  参数[" + i + "]: " + param.getSimpleName() + " -> " + paramType);
            // 强转代码拼接
            codeBuilder.append("(").append(paramType).append(") args[").append(i).append("]");
            if (i < parameters.size() - 1) {
                codeBuilder.append(", ");
            }
        }
        codeBuilder.append(")");

        // 7. 用 JavaPoet 构建一个类
        // 构建方法: public Object create(Object... args)
        MethodSpec createMethod = MethodSpec.methodBuilder("create")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(Object.class)
                .addParameter(Object[].class, "args")
                .varargs(true)
                .addStatement(codeBuilder.toString())
                .build();

        // 接口泛型对齐 ProcessHandler<LoginRecord>
        TypeName interfaceType = ParameterizedTypeName.get(ClassName.get("com.qin.hi", "ProcessHandler"), TypeName.get(typeElement.asType()));

        // 构建类：public class XXXFactory implements ProcessHandler<XXX>
        TypeSpec factoryClass = TypeSpec.classBuilder(factoryClassName)
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(interfaceType)
                .addMethod(createMethod)
                .build();

        // 8. 真正写出到磁盘中 (生成 .java 文件)
        JavaFile.builder(packageName, factoryClass)
                .build()
                .writeTo(filer);

        messager.printMessage(Diagnostic.Kind.NOTE, ">>> 生成完毕: " + factoryClassName);
    }
}
