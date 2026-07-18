package com.qin.hi.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface DbResult {

    ProcessMode mode() default ProcessMode.FAST;

    enum ProcessMode {

        FAST,

        SNAKE_CASE,

        STANDARD
    }
}
