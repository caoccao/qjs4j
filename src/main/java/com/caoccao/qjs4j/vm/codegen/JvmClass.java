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

package com.caoccao.qjs4j.vm.codegen;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A class file under construction, as chapter 4 of the Java Virtual Machine Specification defines it. This covers what
 * {@link LoopCompiler} needs: static fields, methods, and references to members that exist.
 */
final class JvmClass {
    private static final int ACC_FINAL = 0x0010;
    static final int ACC_STATIC = 0x0008;
    private static final int ACC_SUPER = 0x0020;
    private static final int ACC_SYNTHETIC = 0x1000;
    private static final int CONSTANT_CLASS = 7;
    private static final int CONSTANT_DOUBLE = 6;
    private static final int CONSTANT_FIELD = 9;
    private static final int CONSTANT_INTEGER = 3;
    private static final int CONSTANT_INTERFACE_METHOD = 11;
    private static final int CONSTANT_LONG = 5;
    private static final int CONSTANT_METHOD = 10;
    private static final int CONSTANT_NAME_AND_TYPE = 12;
    private static final int CONSTANT_STRING = 8;
    private static final int CONSTANT_UTF8 = 1;
    private static final int MAGIC = 0xCAFEBABE;
    /** Java 17, the oldest release that the project supports. */
    private static final int VERSION = 61;

    /** The index of each constant by its tag and its content. */
    private final Map<List<Object>, Integer> constants = new HashMap<>();
    private int fieldCount;
    private final Bytes fields = new Bytes();
    private int methodCount;
    private final Bytes methods = new Bytes();
    /** The binary name with slashes. */
    private final String name;
    private int nextConstant = 1;
    private final Bytes pool = new Bytes();
    private final Class<?> superclass;

    JvmClass(String name, Class<?> superclass) {
        this.name = name;
        this.superclass = superclass;
    }

    /** Declare a static final field of this class, and return the constant that refers to it. */
    int addConstantField(String field, Class<?> type) {
        fields.u2(ACC_STATIC | ACC_FINAL).u2(utf8(field)).u2(utf8(type.descriptorString())).u2(0);
        fieldCount++;
        return member(CONSTANT_FIELD, name, field, type.descriptorString());
    }

    void addMethod(int access, String method, String descriptor, JvmCode code) {
        methods.u2(access).u2(utf8(method)).u2(utf8(descriptor)).u2(1).u2(utf8("Code"));
        code.writeTo(methods);
        methodCount++;
    }

    private int classNamed(String internalName) {
        return indirect(CONSTANT_CLASS, utf8(internalName));
    }

    /** The constant of a class. */
    int constant(Class<?> type) {
        return classNamed(type.isArray() ? type.descriptorString() : internalName(type));
    }

    int constant(double value) {
        return constantOfTwo(CONSTANT_DOUBLE, Double.doubleToRawLongBits(value));
    }

    int constant(int value) {
        List<Object> key = List.of(CONSTANT_INTEGER, value);
        Integer known = constants.get(key);
        if (known != null) {
            return known;
        }
        pool.u1(CONSTANT_INTEGER).u4(value);
        return enter(key, 1);
    }

    int constant(long value) {
        return constantOfTwo(CONSTANT_LONG, value);
    }

    int constant(Member member) {
        int tag = member.parameters == null
                ? CONSTANT_FIELD
                : member.owner.isInterface() ? CONSTANT_INTERFACE_METHOD : CONSTANT_METHOD;
        return member(tag, internalName(member.owner), member.name, member.descriptor());
    }

    int constant(String value) {
        return indirect(CONSTANT_STRING, utf8(value));
    }

    /** A constant with eight bytes, which takes two places in the pool. */
    private int constantOfTwo(int tag, long bits) {
        List<Object> key = List.of(tag, bits);
        Integer known = constants.get(key);
        if (known != null) {
            return known;
        }
        pool.u1(tag).u4((int) (bits >>> 32)).u4((int) bits);
        return enter(key, 2);
    }

    private int enter(List<Object> key, int size) {
        int index = nextConstant;
        nextConstant += size;
        constants.put(key, index);
        return index;
    }

    private int indirect(int tag, int index) {
        List<Object> key = List.of(tag, index);
        Integer known = constants.get(key);
        if (known != null) {
            return known;
        }
        pool.u1(tag).u2(index);
        return enter(key, 1);
    }

    private int member(int tag, String owner, String member, String descriptor) {
        return pair(tag, classNamed(owner), pair(CONSTANT_NAME_AND_TYPE, utf8(member), utf8(descriptor)));
    }

    /** A constant that refers to two others. */
    private int pair(int tag, int first, int second) {
        List<Object> key = List.of(tag, first, second);
        Integer known = constants.get(key);
        if (known != null) {
            return known;
        }
        pool.u1(tag).u2(first).u2(second);
        return enter(key, 1);
    }

    /** The constant of this class. */
    int self() {
        return classNamed(name);
    }

    /** The constant of the constructor of this class without parameters. */
    int selfConstructor() {
        return member(CONSTANT_METHOD, name, "<init>", "()V");
    }

    byte[] toByteArray() {
        int type = classNamed(name);
        int parent = constant(superclass);
        Bytes file = new Bytes().u4(MAGIC).u2(0).u2(VERSION).u2(nextConstant).append(pool);
        file.u2(ACC_FINAL | ACC_SUPER | ACC_SYNTHETIC).u2(type).u2(parent).u2(0);
        return file.u2(fieldCount).append(fields).u2(methodCount).append(methods).u2(0).toByteArray();
    }

    /** The constant of a name or a descriptor, which only has ASCII characters. */
    int utf8(String value) {
        List<Object> key = List.of(CONSTANT_UTF8, value);
        Integer known = constants.get(key);
        if (known != null) {
            return known;
        }
        pool.u1(CONSTANT_UTF8).u2(value.length());
        for (int i = 0; i < value.length(); i++) {
            pool.u1(value.charAt(i));
        }
        return enter(key, 1);
    }

    private static String internalName(Class<?> type) {
        return type.getName().replace('.', '/');
    }

    /** Big-endian binary data that grows as needed. */
    static final class Bytes {
        private byte[] data = new byte[256];
        private int size;

        Bytes append(Bytes other) {
            reserve(other.size);
            System.arraycopy(other.data, 0, data, size, other.size);
            size += other.size;
            return this;
        }

        private void reserve(int count) {
            if (size + count > data.length) {
                data = Arrays.copyOf(data, Math.max(2 * data.length, size + count));
            }
        }

        /** Replace two bytes that a jump has left open. */
        void set2(int position, int value) {
            data[position] = (byte) (value >>> 8);
            data[position + 1] = (byte) value;
        }

        int size() {
            return size;
        }

        byte[] toByteArray() {
            return Arrays.copyOf(data, size);
        }

        Bytes u1(int value) {
            reserve(1);
            data[size++] = (byte) value;
            return this;
        }

        Bytes u2(int value) {
            return u1(value >>> 8).u1(value);
        }

        Bytes u4(int value) {
            return u2(value >>> 16).u2(value);
        }
    }

    /**
     * A field or a method that the code uses. The JVM looks for it when the code runs for the first time. A look at the
     * class here would load all the classes that its other members name.
     *
     * @param type
     *            the type of the field or of what the method returns
     * @param parameters
     *            the types of the parameters, or null for a field
     */
    record Member(Class<?> owner, String name, boolean isStatic, Class<?> type, Class<?>... parameters) {
        String descriptor() {
            if (parameters == null) {
                return type.descriptorString();
            }
            StringBuilder descriptor = new StringBuilder("(");
            for (Class<?> parameter : parameters) {
                descriptor.append(parameter.descriptorString());
            }
            return descriptor.append(')').append(type.descriptorString()).toString();
        }

        static Member constructor(Class<?> owner) {
            return new Member(owner, "<init>", false, void.class);
        }

        static Member field(Class<?> owner, String name, Class<?> type) {
            return new Member(owner, name, false, type, (Class<?>[]) null);
        }

        boolean isConstructor() {
            return name.startsWith("<");
        }

        static Member method(Class<?> owner, String name, Class<?> type, Class<?>... parameters) {
            return new Member(owner, name, false, type, parameters);
        }

        static Member staticMethod(Class<?> owner, String name, Class<?> type, Class<?>... parameters) {
            return new Member(owner, name, true, type, parameters);
        }
    }
}
