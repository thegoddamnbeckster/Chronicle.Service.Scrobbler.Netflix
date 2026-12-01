package com.chronicle.netflix.core;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;

/** A very small test runner, so the tests need nothing but the JDK. Every method named
 *  test... in the listed classes is run on a fresh instance. */
public final class Tests {
    public static void main(String[] args) throws Exception {
        int passed = 0, failed = 0;
        for (String name : args) {
            Class<?> suite = Class.forName(name);
            Method[] methods = suite.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            for (Method method : methods) {
                if (!method.getName().startsWith("test")) continue;
                java.lang.reflect.Constructor<?> make = suite.getDeclaredConstructor();
                make.setAccessible(true);
                method.setAccessible(true);
                try {
                    method.invoke(make.newInstance());
                    passed++;
                } catch (java.lang.reflect.InvocationTargetException e) {
                    failed++;
                    System.out.println("FAIL " + suite.getSimpleName() + "." + method.getName());
                    e.getCause().printStackTrace(System.out);
                }
            }
        }
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 && passed > 0 ? 0 : 1);
    }

    static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("expected " + expected + " but was " + actual);
    }

    static void yes(boolean value, String what) {
        if (!value) throw new AssertionError(what);
    }
}
