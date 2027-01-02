/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.core.interop;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.math.BigInteger;
import java.util.*;

/**
 * Optional Rhino-style access to public Java classes and instances. The reflection APIs used here are available on
 * Android 10 (API 29). Class lookup uses the thread context class loader captured when the bridge is created.
 */
public final class JavaInterop {
    private final Map<Class<?>, JSNativeFunction> classes = new HashMap<>();
    private final ClassLoader classLoader;
    private final JSContext context;
    private final ReferenceQueue<Object> deadObjects = new ReferenceQueue<>();
    private final Map<IdentityReference, WeakReference<JSJavaObject>> objects = new HashMap<>();
    private final boolean privateAccess;
    private final Map<JSValue, Class<?>> wrappedClasses = new IdentityHashMap<>();

    public JavaInterop(JSContext context) {
        this.context = Objects.requireNonNull(context);
        privateAccess = context.getRuntime().getOptions().isJavaInteropPrivateAccessEnabled();
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        this.classLoader = loader != null ? loader : JavaInterop.class.getClassLoader();
    }

    /** Release cached class wrappers and weak instance handles when the context closes. */
    public void clear() {
        classes.clear();
        wrappedClasses.clear();
        objects.clear();
        while (deadObjects.poll() != null) {
            // Drain references queued before shutdown.
        }
    }

    private JSValue construct(Class<?> type, JSValue thisArg, JSValue[] args) {
        JavaOverloadResolver.Invocation invocation;
        try {
            Constructor<?>[] constructors = privateAccess ? type.getDeclaredConstructors() : type.getConstructors();
            if (privateAccess) {
                for (Constructor<?> constructor : constructors) {
                    openMember(constructor);
                }
            }
            invocation = JavaOverloadResolver.resolve(Arrays.asList(constructors), args, this::unwrap);
        } catch (JavaOverloadResolver.ConversionException exception) {
            return conversionError(exception);
        }
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        try {
            Object instance = ((Constructor<?>) invocation.executable()).newInstance(invocation.arguments());
            JSJavaObject object = wrapObject(instance);
            if (thisArg instanceof JSObject receiver) {
                object.setPrototype(receiver.getPrototype());
            }
            return object;
        } catch (InvocationTargetException exception) {
            return throwJavaException(exception.getCause());
        } catch (ReflectiveOperationException exception) {
            return context.throwTypeError("Cannot construct Java class " + type.getName() + ": " + exception);
        }
    }

    private JSValue conversionError(IllegalArgumentException exception) {
        return context.hasPendingException()
                ? context.getPendingException()
                : context.throwTypeError(exception.getMessage());
    }

    private JSProxy createPackage(String name) {
        JSObject target = context.createJSObject();
        target.setPrototype(null);
        target.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, new JSString("JavaPackage"),
                JSPropertyDescriptor.DataState.Configurable);
        JSObject handler = context.createJSObject();
        handler.set("get", function("get", 3, (ctx, thisArg, args) -> {
            if (!(args[1] instanceof JSString property)) {
                return args[1] instanceof JSSymbol symbol
                        ? target.get(JSPropertyKey.fromSymbol(symbol))
                        : JSUndefined.INSTANCE;
            }
            String member = property.value();
            JSPropertyKey key = JSPropertyKey.fromString(member);
            if (target.hasOwnProperty(key)) {
                return target.get(key);
            }
            String qualifiedName = name.isEmpty() ? member : name + "." + member;
            Class<?> type = findClass(qualifiedName);
            JSValue value = type != null && (privateAccess || Modifier.isPublic(type.getModifiers()))
                    ? importClass(type)
                    : createPackage(qualifiedName);
            target.set(key, value);
            return value;
        }));
        return new JSProxy(context, target, handler);
    }

    void defineArrayElement(JSJavaObject object, JSPropertyKey key, int index) {
        Class<?> type = object.toJavaObject().getClass();
        object.defineProperty(key, function("get " + index, 0, (ctx, thisArg, args) -> {
            Object receiver = receiver(thisArg, type);
            return context.hasPendingException()
                    ? context.getPendingException()
                    : wrapResult(Array.get(receiver, index));
        }), function("set " + index, 1, (ctx, thisArg, args) -> {
            Object receiver = receiver(thisArg, type);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            Object converted;
            try {
                converted = JavaOverloadResolver.convert(args.length == 0 ? JSUndefined.INSTANCE : args[0],
                        type.getComponentType(), this::unwrap);
            } catch (JavaOverloadResolver.ConversionException exception) {
                return conversionError(exception);
            }
            if (!context.hasPendingException()) {
                Array.set(receiver, index, converted);
            }
            return JSUndefined.INSTANCE;
        }), JSPropertyDescriptor.AccessorState.Enumerable);
    }

    private void defineField(JSObject object, Field field, boolean isStatic) {
        if (!Modifier.isPublic(field.getModifiers())) {
            for (JSObject current = object; current != null; current = current.getPrototype()) {
                JSPropertyDescriptor descriptor = current
                        .getOwnPropertyDescriptor(JSPropertyKey.fromString(field.getName()));
                if (descriptor != null && descriptor.isDataDescriptor()
                        && descriptor.getValue() instanceof JSFunction) {
                    return;
                }
            }
        }
        Class<?> owner = field.getDeclaringClass();
        JSNativeFunction getter = function("get " + field.getName(), 0, (ctx, thisArg, args) -> {
            Object receiver = isStatic ? null : receiver(thisArg, owner);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            try {
                return wrapResult(field.get(receiver));
            } catch (IllegalAccessException exception) {
                return context.throwTypeError("Cannot read Java field " + field + ": " + exception.getMessage());
            }
        });
        JSNativeFunction setter = Modifier.isFinal(field.getModifiers())
                ? null
                : function("set " + field.getName(), 1, (ctx, thisArg, args) -> {
                    Object receiver = isStatic ? null : receiver(thisArg, owner);
                    if (context.hasPendingException()) {
                        return context.getPendingException();
                    }
                    Object value;
                    try {
                        value = JavaOverloadResolver.convert(args.length == 0 ? JSUndefined.INSTANCE : args[0],
                                field.getType(), this::unwrap);
                    } catch (JavaOverloadResolver.ConversionException exception) {
                        return conversionError(exception);
                    }
                    if (context.hasPendingException()) {
                        return context.getPendingException();
                    }
                    try {
                        field.set(receiver, value);
                        return JSUndefined.INSTANCE;
                    } catch (IllegalAccessException exception) {
                        return context.throwTypeError("Cannot write Java field " + field.getName());
                    }
                });
        object.defineProperty(JSPropertyKey.fromString(field.getName()), getter, setter,
                JSPropertyDescriptor.AccessorState.Enumerable);
    }

    private Collection<Field> fields(Class<?> type) {
        Map<String, Field> fields = new LinkedHashMap<>();
        if (privateAccess) {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                for (Field field : current.getDeclaredFields()) {
                    if (!field.isSynthetic() && !fields.containsKey(field.getName())) {
                        openMember(field);
                        fields.put(field.getName(), field);
                    }
                }
            }
        }
        for (Field field : type.getFields()) {
            fields.putIfAbsent(field.getName(), field);
        }
        return fields.values();
    }

    private Class<?> findClass(String name) {
        String candidate = name;
        while (true) {
            try {
                return Class.forName(candidate, false, classLoader);
            } catch (ClassNotFoundException exception) {
                int separator = candidate.lastIndexOf('.');
                if (separator < 0) {
                    return null;
                }
                candidate = candidate.substring(0, separator) + '$' + candidate.substring(separator + 1);
            }
        }
    }

    private JSNativeFunction function(String name, int length, JSNativeCallback callback) {
        JSNativeFunction function = new JSNativeFunction(context, name, length, callback);
        function.initializePrototypeChain(context);
        return function;
    }

    /**
     * Return the constructor wrapper for a Java class, without binding its simple name globally.
     *
     * @param type
     *            the Java class
     * @return its script constructor and static members
     */
    public JSNativeFunction importClass(Class<?> type) {
        context.requireOpen();
        Objects.requireNonNull(type);
        JSNativeFunction cached = classes.get(type);
        if (cached != null) {
            return cached;
        }
        JSNativeFunction constructor = new JSNativeFunction(context, type.getSimpleName(), 0,
                (ctx, thisArg, args) -> construct(type, thisArg, args), true, true);
        constructor.initializePrototypeChain(context);
        classes.put(type, constructor);
        wrappedClasses.put(constructor, type);
        JSObject prototype = (JSObject) constructor.get(JSPropertyKey.PROTOTYPE);
        context.transferPrototype(prototype, JSObject.NAME);
        prototype.defineProperty(JSPropertyKey.CONSTRUCTOR, constructor,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        constructor.defineProperty(JSPropertyKey.fromString("class"),
                function("get class", 0, (ctx, thisArg, args) -> wrapObject(type)), null,
                JSPropertyDescriptor.AccessorState.None);
        installMethods(prototype, type, false);
        installMethods(constructor, type, true);
        for (Field field : fields(type)) {
            if (Modifier.isStatic(field.getModifiers())) {
                defineField(constructor, field, true);
            }
        }
        Set<Class<?>> nestedClasses = new LinkedHashSet<>(Arrays.asList(type.getClasses()));
        if (privateAccess) {
            nestedClasses.addAll(Arrays.asList(type.getDeclaredClasses()));
        }
        for (Class<?> nested : nestedClasses) {
            if (!constructor.hasOwnProperty(JSPropertyKey.fromString(nested.getSimpleName()))) {
                constructor.set(nested.getSimpleName(), importClass(nested));
            }
        }
        constructor.defineProperty(JSPropertyKey.SYMBOL_HAS_INSTANCE,
                function("[Symbol.hasInstance]", 1,
                        (ctx, thisArg,
                                args) -> JSBoolean.valueOf(args.length > 0 && args[0] instanceof JSJavaObject object
                                        && type.isInstance(object.toJavaObject()))),
                JSPropertyDescriptor.DataState.Configurable);
        return constructor;
    }

    /** Install Java.type, Packages, java, javax, and the Rhino-style importClass helper. */
    public void installGlobals() {
        context.requireOpen();
        JSObject java = context.createJSObject();
        java.set("type", function("type", 1, (ctx, thisArg, args) -> {
            if (args.length != 1 || !(args[0] instanceof JSString name)) {
                return context.throwTypeError("Java.type requires a Java class name string");
            }
            Class<?> type = findClass(name.value());
            return type == null || (!privateAccess && !Modifier.isPublic(type.getModifiers()))
                    ? context.throwTypeError("Cannot find accessible Java class " + name.value())
                    : importClass(type);
        }));
        JSObject global = context.getGlobalObject();
        global.defineProperty(JSPropertyKey.fromString("Java"), java,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        JSProxy packages = createPackage("");
        global.defineProperty(JSPropertyKey.fromString("Packages"), packages,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        global.defineProperty(JSPropertyKey.fromString("java"), packages.get("java"),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        global.defineProperty(JSPropertyKey.fromString("javax"), packages.get("javax"),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        global.defineProperty(JSPropertyKey.fromString("importClass"),
                function("importClass", 1, (ctx, thisArg, args) -> {
                    for (JSValue value : args) {
                        Class<?> type = wrappedClasses.get(value);
                        if (type == null) {
                            return context.throwTypeError("importClass requires Java class wrappers");
                        }
                        global.set(type.getSimpleName(), value);
                    }
                    return JSUndefined.INSTANCE;
                }), JSPropertyDescriptor.DataState.ConfigurableWritable);
    }

    private void installMethods(JSObject object, Class<?> type, boolean isStatic) {
        Map<String, List<Method>> methods = new TreeMap<>();
        for (Method method : methods(type)) {
            if (Modifier.isStatic(method.getModifiers()) != isStatic || method.isBridge() || method.isSynthetic()) {
                continue;
            }
            Method accessible = privateAccess ? method : accessibleMethod(type, method);
            if (accessible != null) {
                List<Method> overloads = methods.computeIfAbsent(method.getName(), key -> new ArrayList<>());
                if (!overloads.contains(accessible)) {
                    overloads.add(accessible);
                }
            }
        }
        for (Map.Entry<String, List<Method>> entry : methods.entrySet()) {
            object.defineProperty(JSPropertyKey.fromString(entry.getKey()),
                    function(entry.getKey(), entry.getValue().get(0).getParameterCount(),
                            (ctx, thisArg, args) -> invoke(type, isStatic, entry.getValue(), thisArg, args)),
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
        }
        Map<String, Method> getters = new TreeMap<>();
        Map<String, List<Method>> setters = new TreeMap<>();
        for (List<Method> overloads : methods.values()) {
            for (Method method : overloads) {
                String name = method.getName();
                if (method.getParameterCount() == 0 && method.getReturnType() != void.class) {
                    if (name.startsWith("get") && name.length() > 3 && !name.equals("getClass")) {
                        getters.putIfAbsent(beanName(name.substring(3)), method);
                    } else if (name.startsWith("is") && name.length() > 2
                            && (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class)) {
                        getters.put(beanName(name.substring(2)), method);
                    }
                } else if (name.startsWith("set") && name.length() > 3 && method.getParameterCount() == 1) {
                    setters.computeIfAbsent(beanName(name.substring(3)), key -> new ArrayList<>()).add(method);
                }
            }
        }
        Set<String> names = new TreeSet<>(getters.keySet());
        names.addAll(setters.keySet());
        for (String name : names) {
            JSPropertyKey key = JSPropertyKey.fromString(name);
            if (object.hasOwnProperty(key)) {
                continue;
            }
            Method getter = getters.get(name);
            List<Method> setter = setters.get(name);
            object.defineProperty(key,
                    getter == null
                            ? null
                            : function("get " + name, 0,
                                    (ctx, thisArg, args) -> invoke(type, isStatic, Collections.singletonList(getter),
                                            thisArg, args)),
                    setter == null
                            ? null
                            : function("set " + name, 1,
                                    (ctx, thisArg, args) -> invoke(type, isStatic, setter, thisArg, args)),
                    JSPropertyDescriptor.AccessorState.Enumerable);
        }
    }

    private JSValue invoke(Class<?> type, boolean isStatic, List<Method> methods, JSValue thisArg, JSValue[] args) {
        Object receiver = isStatic ? null : receiver(thisArg, type);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        JavaOverloadResolver.Invocation invocation;
        try {
            invocation = JavaOverloadResolver.resolve(methods, args, this::unwrap);
        } catch (JavaOverloadResolver.ConversionException exception) {
            return conversionError(exception);
        }
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        try {
            Method method = (Method) invocation.executable();
            Object result = method.invoke(receiver, invocation.arguments());
            return method.getReturnType() == void.class ? JSUndefined.INSTANCE : wrapResult(result);
        } catch (InvocationTargetException exception) {
            return throwJavaException(exception.getCause());
        } catch (IllegalAccessException exception) {
            return context.throwTypeError(
                    "Cannot call Java method " + invocation.executable() + ": " + exception.getMessage());
        }
    }

    private Collection<Method> methods(Class<?> type) {
        Map<String, Method> methods = new LinkedHashMap<>();
        if (privateAccess) {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (!method.isBridge() && !method.isSynthetic()) {
                        Method accessible = Modifier.isPublic(method.getModifiers())
                                ? accessibleMethod(type, method)
                                : null;
                        if (accessible == null) {
                            openMember(method);
                            accessible = method;
                        }
                        methods.putIfAbsent(method.getName() + Arrays.toString(method.getParameterTypes()), accessible);
                    }
                }
            }
        }
        for (Method method : type.getMethods()) {
            if (!method.isBridge() && !method.isSynthetic()) {
                Method accessible = accessibleMethod(type, method);
                if (accessible != null) {
                    methods.putIfAbsent(method.getName() + Arrays.toString(method.getParameterTypes()), accessible);
                }
            }
        }
        return methods.values();
    }

    private void openMember(AccessibleObject member) {
        try {
            member.setAccessible(true);
        } catch (SecurityException exception) {
            // Keep the member visible; using it reports the actual reflection access failure to the script.
        } catch (RuntimeException exception) {
            // Avoid a dependency on the Java 9 exception class, which is absent on Android 10.
            if (!exception.getClass().getName().equals("java.lang.reflect.InaccessibleObjectException")) {
                throw exception;
            }
        }
    }

    private Object receiver(JSValue value, Class<?> type) {
        if (value instanceof JSJavaObject object && type.isInstance(object.toJavaObject())) {
            return object.toJavaObject();
        }
        context.throwTypeError("Incompatible Java receiver for " + type.getName());
        return null;
    }

    private JSValue throwJavaException(Throwable cause) {
        if (cause instanceof Error error) {
            throw error;
        }
        if (cause instanceof JSTerminationException termination) {
            throw termination;
        }
        if (cause instanceof JSException exception) {
            throw exception;
        }
        if (cause instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        // A reflected application's exception crosses this explicitly opted-in host boundary as a script error.
        JSError error = context.throwError(cause.toString());
        error.set("javaException", wrapObject(cause));
        return error;
    }

    /**
     * Recover a wrapped Java instance or class; ordinary script values use their existing data conversion.
     *
     * @param value
     *            the script value
     * @return the original Java value, or the converted script data
     */
    public Object unwrap(JSValue value) {
        context.requireOpen();
        Class<?> type = wrappedClasses.get(value);
        if (type != null) {
            return type;
        }
        if (value instanceof JSObject object && !(object instanceof JSJavaObject)) {
            return JavaObjectConverter.convert(object, leaf -> {
                Class<?> wrappedClass = wrappedClasses.get(leaf);
                return wrappedClass != null ? wrappedClass : leaf.toJavaObject();
            });
        }
        return value.toJavaObject();
    }

    /**
     * Convert Java primitives to script values and expose Java classes or instances through live wrappers.
     *
     * @param value
     *            a Java value, including null
     * @return the script value
     */
    public JSValue wrap(Object value) {
        context.requireOpen();
        if (value == null) {
            return JSNull.INSTANCE;
        }
        if (value instanceof JSValue jsValue) {
            return jsValue;
        }
        if (value instanceof Class<?> type) {
            return importClass(type);
        }
        if (value instanceof String string) {
            return new JSString(string);
        }
        if (value instanceof Character character) {
            return new JSString(character.toString());
        }
        if (value instanceof Boolean bool) {
            return JSBoolean.valueOf(bool);
        }
        if (value instanceof BigInteger integer) {
            return new JSBigInt(integer);
        }
        if (value instanceof Number number) {
            return new JSNumber(number.doubleValue());
        }
        return wrapObject(value);
    }

    private JSJavaObject wrapObject(Object value) {
        IdentityReference dead;
        while ((dead = (IdentityReference) deadObjects.poll()) != null) {
            objects.remove(dead);
        }
        IdentityReference key = new IdentityReference(value, deadObjects);
        WeakReference<JSJavaObject> cached = objects.get(key);
        JSJavaObject object = cached == null ? null : cached.get();
        if (object != null) {
            return object;
        }
        object = new JSJavaObject(context, this, value);
        objects.put(key, new WeakReference<>(object));
        Class<?> type = value.getClass();
        object.setPrototype((JSObject) importClass(type).get(JSPropertyKey.PROTOTYPE));
        for (Field field : fields(type)) {
            if (!Modifier.isStatic(field.getModifiers())) {
                defineField(object, field, false);
            }
        }
        if (type.isArray()) {
            object.defineProperty(JSPropertyKey.LENGTH, new JSNumber(Array.getLength(value)),
                    JSPropertyDescriptor.DataState.None);
        }
        return object;
    }

    private JSValue wrapResult(Object value) {
        return value instanceof Class<?> ? wrapObject(value) : wrap(value);
    }

    private static Method accessibleMethod(Class<?> type, Method method) {
        if (Modifier.isPublic(method.getDeclaringClass().getModifiers())) {
            return method;
        }
        for (Class<?> iface : type.getInterfaces()) {
            try {
                Method accessible = accessibleMethod(iface,
                        iface.getMethod(method.getName(), method.getParameterTypes()));
                if (accessible != null) {
                    return accessible;
                }
            } catch (NoSuchMethodException ignored) {
                // This interface does not declare the method.
            }
        }
        Class<?> parent = type.getSuperclass();
        if (parent != null) {
            try {
                return accessibleMethod(parent, parent.getMethod(method.getName(), method.getParameterTypes()));
            } catch (NoSuchMethodException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String beanName(String name) {
        return name.length() > 1 && Character.isUpperCase(name.charAt(0)) && Character.isUpperCase(name.charAt(1))
                ? name
                : Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private static final class IdentityReference extends WeakReference<Object> {
        private final int hash;

        private IdentityReference(Object value, ReferenceQueue<Object> queue) {
            super(value, queue);
            hash = System.identityHashCode(value);
        }

        @Override
        public boolean equals(Object other) {
            Object value = get();
            return this == other
                    || value != null && other instanceof IdentityReference reference && value == reference.get();
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
