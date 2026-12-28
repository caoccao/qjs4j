/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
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
package com.caoccao.qjs4j.vm.function;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.InstanceLayout;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Creates the instances of a class without running its constructors, when each constructor from the class up to its
 * base only stores values. Their {@linkplain ConstructorBody decoded code} is linked into one list that says for each
 * slot of the instance which argument or literal it gets, so the object is allocated once, with its final shape. This
 * is what inlining the constructors and folding their allocations amounts to in V8.
 * <p>
 * The plan belongs to the function that is {@code new.target}, as the initial map does in V8, because that function
 * decides the prototype. It holds while the constructors still inherit from each other and
 * {@linkplain InstanceLayout#matches the prototype chain} has no property that an assignment would find. Checking that
 * runs no script. If a check fails, nothing has happened yet, and the constructors run as usual.
 */
public final class InstancePlan {
    /** Each failure doubles the number of constructions that pass before the next attempt, up to this many times. */
    private static final int MAX_FAILURES = 8;
    private static final int MAX_LEVELS = 8;
    /** Past every argument, where all values are undefined. */
    private static final int NO_ARGUMENT = Integer.MAX_VALUE;
    private int charge;
    private final JSBytecodeFunction constructor;
    private int failures;
    /** For each slot its literal, or what it gets when the argument is undefined. */
    private JSValue[] fallbacks;
    /** The slots that get a new array or object, complemented for an object; null for none. */
    private int[] freshSlots;
    /** Null until the plan is linked. */
    private InstanceLayout layout;
    private JSBytecodeFunction[] parents;
    /** Constructions to pass before linking. The first instance is often the only one. */
    private int skip;
    /** For each slot the index of an argument, or {@link #NO_ARGUMENT}. */
    private int[] sources;
    /** Whether the first attempt to link is still to come. */
    private boolean untried = true;

    private InstancePlan(JSBytecodeFunction constructor, int failures) {
        this.constructor = constructor;
        this.failures = failures;
        skip = 1 << failures;
    }

    /** Whether the activations would get past their checks, have room for their operands and not poll the host. */
    private boolean canRun(VirtualMachine virtualMachine) {
        StackFrame frame = virtualMachine.currentFrame;
        int depth = frame == null ? 0 : frame.getFrameDepth();
        int levels = parents.length + 1;
        return constructor.getRealmContext() == virtualMachine.context && virtualMachine.interruptCounter > charge
                && depth + levels <= virtualMachine.context.getMaxCallDepth() && virtualMachine.pendingException == null
                && !virtualMachine.context.hasPendingException()
                && virtualMachine.valueStack.reserve(levels * ConstructorBody.MAX_STACK);
    }

    private JSObject create(JSContext context, JSObject prototype, JSStackValue[] arguments, int first, int count) {
        int[] slots = sources;
        JSValue[] values = new JSValue[slots.length];
        for (int i = 0; i < slots.length; i++) {
            int source = slots[i];
            JSValue value = source < count ? (JSValue) arguments[first + source] : JSUndefined.INSTANCE;
            values[i] = value != JSUndefined.INSTANCE ? value : fallbacks[i];
        }
        if (freshSlots != null) {
            for (int slot : freshSlots) {
                if (slot >= 0) {
                    values[slot] = context.createJSArray(JSValue.NO_ARGS, 0, 0);
                } else {
                    values[~slot] = context.createJSObject();
                }
            }
        }
        return layout.create(context, prototype, values);
    }

    private void fail() {
        layout = null;
        // Keep neither former parents nor their literals alive.
        parents = null;
        fallbacks = null;
        skip = 1 << failures;
        failures = Math.min(failures + 1, MAX_FAILURES);
    }

    private boolean hasSameParents() {
        JSObject parent = constructor;
        for (JSBytecodeFunction expected : parents) {
            parent = parent.getPrototype();
            if (parent != expected) {
                return false;
            }
        }
        return true;
    }

    private void link(JSContext context, JSObject prototype) {
        Linker linker = new Linker(context, prototype);
        if (!linker.link(constructor)) {
            fail();
            return;
        }
        parents = linker.levels.stream().skip(1).map(level -> level.constructor).toArray(JSBytecodeFunction[]::new);
        charge = linker.levels.stream().mapToInt(level -> level.body.charge).sum();
        linker.transferSources(this);
        layout = linker.layout.build();
    }

    /**
     * Find a linked plan for a constructor whose code has one, or prepare it for a later construction.
     *
     * @return the plan, or null to run the constructor
     */
    private static InstancePlan prepare(VirtualMachine virtualMachine, JSBytecodeFunction constructor,
            JSBytecodeFunction target) {
        if (constructor.getTemplate().caches.getConstructorBody(constructor) == null) {
            return null;
        }
        InstancePlan plan = target.getInstancePlan();
        if (plan == null) {
            target.setInstancePlan(new InstancePlan(constructor, 0));
            return null;
        }
        if (plan.constructor != constructor) {
            // While the plan of a derived constructor is not linked, its super calls come here with the same target.
            // They take the plan over only once it has failed, because a plan for all levels saves more.
            if (plan.layout == null && !plan.untried) {
                target.setInstancePlan(new InstancePlan(constructor, plan.failures));
            }
            return null;
        }
        if (--plan.skip >= 0) {
            return null;
        }
        plan.untried = false;
        JSObject prototype = target.getInstancePrototype();
        if (prototype == null || target.getRealmContext() != virtualMachine.context) {
            plan.fail();
            return null;
        }
        plan.link(virtualMachine.context, prototype);
        return plan.layout == null ? null : plan;
    }

    /**
     * Create the instance that {@code Construct(constructor, arguments, newTarget)} returns.
     *
     * @param arguments
     *            an array that holds the arguments, such as the operand stack
     * @param first
     *            the index of the first argument
     * @return the instance, or null to run the constructor, with nothing changed
     */
    public static JSObject tryConstruct(VirtualMachine virtualMachine, JSBytecodeFunction constructor,
            JSValue newTarget, JSStackValue[] arguments, int first, int count) {
        if (!(newTarget instanceof JSBytecodeFunction target)) {
            return null;
        }
        InstancePlan plan = target.getInstancePlan();
        if (plan == null || plan.constructor != constructor || plan.layout == null) {
            plan = prepare(virtualMachine, constructor, target);
            if (plan == null) {
                return null;
            }
        }
        if (!plan.canRun(virtualMachine)) {
            return null;
        }
        JSObject prototype = target.getInstancePrototype();
        if (prototype == null || !plan.hasSameParents() || !plan.layout.matches(prototype)) {
            plan.fail();
            return null;
        }
        virtualMachine.interruptCounter -= plan.charge;
        return plan.create(virtualMachine.context, prototype, arguments, first, count);
    }

    /** One constructor of the chain. */
    private static final class Level {
        /** The sources of the arguments, or null for those of the call itself. */
        final int[] arguments;
        final ConstructorBody body;
        final JSBytecodeFunction constructor;
        /** The source of each operand of the body, or null until it is resolved. */
        final Integer[] resolved;

        Level(JSBytecodeFunction constructor, ConstructorBody body, int[] arguments) {
            this.constructor = constructor;
            this.body = body;
            this.arguments = arguments;
            resolved = new Integer[body.operands.length];
        }

        /** Each evaluation of a class has private names of its own. */
        JSPropertyKey privateKey(JSPropertyKey key) {
            IdentityHashMap<JSSymbol, JSSymbol> names = constructor.getClassPrivateSymbolRemap();
            JSSymbol name = names == null ? null : names.get(key.asSymbol());
            return name == null ? key : JSPropertyKey.fromSymbol(name);
        }
    }

    /**
     * Follows the arguments from the outermost constructor to the base, then the stores back down. A source is the
     * index of an argument of the call, or the complement of the index of an operand.
     */
    private static final class Linker {
        /** The source of an argument that the call does not pass: the first operand. */
        private static final int MISSING = -1;
        private final JSContext context;
        private final InstanceLayout.Builder layout;
        final List<Level> levels = new ArrayList<>();
        private final List<Object> operands = new ArrayList<>(List.of(JSUndefined.INSTANCE));
        /** The source of the value in each slot. */
        private final List<Integer> slots = new ArrayList<>();

        Linker(JSContext context, JSObject prototype) {
            this.context = context;
            layout = new InstanceLayout.Builder(context, prototype);
        }

        private boolean apply(Level level) {
            Object[] values = level.body.operands;
            // Read what the parents have stored before this constructor changes it.
            for (int i = 0; i < values.length; i++) {
                if (values[i] instanceof ConstructorBody.ParentField field) {
                    int slot = layout.find(field.key());
                    if (slot < 0) {
                        return false;
                    }
                    level.resolved[i] = slots.get(slot);
                }
            }
            for (ConstructorBody.Store store : level.body.stores) {
                int slot = switch (store.kind()) {
                    case ASSIGN -> layout.assign(store.key());
                    case DEFINE -> layout.define(store.key());
                    case DEFINE_PRIVATE -> layout.definePrivate(level.privateKey(store.key()));
                    case ASSIGN_PRIVATE -> layout.find(level.privateKey(store.key()));
                };
                if (slot < 0) {
                    return false;
                }
                int source = resolve(level, store.source());
                if (slot == slots.size()) {
                    slots.add(source);
                } else {
                    slots.set(slot, source);
                }
            }
            return true;
        }

        /** An argument that a parameter with a default takes. */
        private int applyDefault(int argument, JSValue value) {
            Object known = argument < 0 ? operands.get(~argument) : null;
            if (known == JSUndefined.INSTANCE) {
                return operand(value);
            }
            if (known instanceof ConstructorBody.Defaulted outer && outer.value() == JSUndefined.INSTANCE) {
                return operand(new ConstructorBody.Defaulted(outer.parameter(), value));
            }
            // A literal, a new value, or an argument whose own default applies first.
            return known == null ? operand(new ConstructorBody.Defaulted(argument, value)) : argument;
        }

        boolean link(JSBytecodeFunction constructor) {
            int[] arguments = null;
            Level level;
            JSObject next = constructor;
            do {
                if (levels.size() == MAX_LEVELS || !(next instanceof JSBytecodeFunction function)
                        || !function.isConstructor() || function.getRealmContext() != context) {
                    return false;
                }
                ConstructorBody body = function.getTemplate().caches.getConstructorBody(function);
                if (body == null || body.readsUndefined && !function.resolvesFreeNamesGlobally()) {
                    return false;
                }
                level = new Level(function, body, arguments);
                levels.add(level);
                if (body.superArguments != null && body.superArguments != ConstructorBody.ALL_ARGUMENTS) {
                    arguments = new int[body.superArguments.length];
                    for (int i = 0; i < arguments.length; i++) {
                        arguments[i] = resolve(level, body.superArguments[i]);
                    }
                }
                next = next.getPrototype();
            } while (level.body.superArguments != null);
            for (int i = levels.size() - 1; i >= 0; i--) {
                if (!apply(levels.get(i))) {
                    return false;
                }
            }
            return !sharesFreshValue();
        }

        private int operand(Object operand) {
            operands.add(operand);
            return -operands.size();
        }

        /** Express a source of one constructor in the arguments of the call. */
        private int resolve(Level level, int source) {
            if (source >= 0) {
                int[] arguments = level.arguments;
                return arguments == null ? source : source < arguments.length ? arguments[source] : MISSING;
            }
            Integer resolved = level.resolved[~source];
            if (resolved == null) {
                Object operand = level.body.operands[~source];
                resolved = operand instanceof ConstructorBody.Defaulted defaulted
                        ? applyDefault(resolve(level, defaulted.parameter()), defaulted.value())
                        : operand(operand);
                level.resolved[~source] = resolved;
            }
            return resolved;
        }

        /** Whether two properties would get the same new array or object. */
        private boolean sharesFreshValue() {
            for (int slot = 0; slot < slots.size(); slot++) {
                int source = slots.get(slot);
                if (source < 0 && operands.get(~source) instanceof ConstructorBody.Fresh
                        && slots.lastIndexOf(source) != slot) {
                    return true;
                }
            }
            return false;
        }

        /** Split the sources of the slots into arguments, fallbacks and values that each instance gets anew. */
        void transferSources(InstancePlan plan) {
            int[] arguments = new int[slots.size()];
            JSValue[] fallbacks = new JSValue[arguments.length];
            int[] fresh = new int[arguments.length];
            int freshCount = 0;
            for (int slot = 0; slot < arguments.length; slot++) {
                int source = slots.get(slot);
                Object operand = source < 0 ? operands.get(~source) : null;
                arguments[slot] = source < 0 ? NO_ARGUMENT : source;
                fallbacks[slot] = operand instanceof JSValue literal ? literal : JSUndefined.INSTANCE;
                if (operand instanceof ConstructorBody.Defaulted defaulted) {
                    arguments[slot] = defaulted.parameter();
                    fallbacks[slot] = defaulted.value();
                } else if (operand instanceof ConstructorBody.Fresh value) {
                    fresh[freshCount++] = value.array() ? slot : ~slot;
                }
            }
            plan.sources = arguments;
            plan.fallbacks = fallbacks;
            plan.freshSlots = freshCount == 0 ? null : Arrays.copyOf(fresh, freshCount);
        }
    }
}
