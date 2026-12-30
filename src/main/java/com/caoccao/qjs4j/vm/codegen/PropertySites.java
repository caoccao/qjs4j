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

package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.property.CachedLayout;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.utils.jvm.JvmClass;
import com.caoccao.qjs4j.utils.jvm.JvmCode;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.PrivateField;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The steps of a loop that look up a property by its name. The caches of the plan know the receivers so far. Their
 * layouts become constants in the code, which compares a receiver with them before it asks the cache, as the optimizing
 * compilers of V8 do.
 * <p>
 * What a receiver inherits stays the same for a batch, because no script runs in between. The first receiver of a
 * layout finds it with the cache, outside of the loop. The others only have to have the same layout and the same
 * prototype.
 */
final class PropertySites {
    private static final JvmClass.Member INHERITS = JvmClass.Member.staticMethod(CachedLayout.class, "inherits",
            boolean.class, JSValue.class, Class.class, JSShape.class, int.class, JSObject.class);
    private static final JvmClass.Member IS_HEIR = JvmClass.Member.staticMethod(CachedLayout.class, "isHeir",
            boolean.class, JSValue.class, Class.class, JSShape.class, int.class);
    private static final JvmClass.Member PROTOTYPE_OF = JvmClass.Member.staticMethod(CachedLayout.class, "prototypeOf",
            JSObject.class, JSValue.class);
    private static final JvmClass.Member READ = JvmClass.Member.staticMethod(CachedLayout.class, "read", JSValue.class,
            JSValue.class, Class.class, JSShape.class, int.class, int.class);
    private static final JvmClass.Member REPLACES = JvmClass.Member.staticMethod(CachedLayout.class, "replaces",
            boolean.class, JSValue.class, JSShape.class, int.class, JSObject.class);

    private final JvmCode code;
    /** Jumps to code that belongs outside of the loop. */
    private final BiConsumer<Integer, Runnable> outside;
    /** The sites by the position of the step, or null for a step without one. */
    private final Site[] sites;

    /**
     * @param compact
     *            whether to leave out the layouts, so that all receivers go to the caches
     */
    PropertySites(JvmCode code, ValueLoop.Step[] steps, boolean compact, BiConsumer<Integer, Runnable> outside) {
        this.code = code;
        this.outside = outside;
        sites = new Site[steps.length];
        Set<JSPropertyKey> stored = new HashSet<>();
        boolean storesAny = false;
        for (ValueLoop.Step step : steps) {
            storesAny |= step.opcode() == GeneralValueLoop.PUT_COMPUTED;
            if (step.opcode() == GeneralValueLoop.PUT_VALUE && step.field() != null) {
                stored.add(step.field().getKey());
            }
        }
        for (int i = 0; i < steps.length; i++) {
            ValueLoop.Step step = steps[i];
            if (step.intrinsic() instanceof PrivateField field) {
                sites[i] = new Site(JSValue.class, compact ? List.of() : field.getLayouts());
                continue;
            }
            boolean finds = step.opcode() == ValueLoop.FIELD || step.opcode() == GeneralValueLoop.PUT_ITEM
                    || step.opcode() == ValueLoop.CALL && step.field() != null && !step.stable();
            if (finds || step.opcode() == GeneralValueLoop.PUT_VALUE && step.field() != null) {
                // A store can change what a prototype has under this name.
                boolean inherits = finds && !storesAny && !stored.contains(step.field().getKey());
                boolean own = step.opcode() == ValueLoop.FIELD || step.opcode() == GeneralValueLoop.PUT_VALUE;
                List<CachedLayout> layouts = step.field().getLayouts();
                layouts.removeIf(layout -> compact || (layout.inherited() ? !inherits : !own));
                sites[i] = new Site(step.opcode() == ValueLoop.CALL
                        ? JSNativeCallback.Pure.class
                        : step.opcode() == ValueLoop.FIELD ? JSValue.class : null, layouts);
            }
        }
    }

    /** Create the variables of the sites. */
    void declare() {
        for (Site site : sites) {
            if (site != null) {
                for (int i = 0; i < site.prototypes.length; i++) {
                    if (site.layouts[i].inherited()) {
                        site.prototypes[i] = code.addLocal(JSObject.class);
                        site.results[i] = site.type == null ? -1 : code.addLocal(site.type);
                    }
                }
            }
        }
    }

    /** Start a batch without anything that a receiver inherits. */
    void enter() {
        for (Site site : sites) {
            if (site != null) {
                for (int i = 0; i < site.prototypes.length; i++) {
                    if (site.layouts[i].inherited()) {
                        code.emit(JvmCode.ACONST_NULL).store(JSObject.class, site.prototypes[i]);
                        if (site.type != null) {
                            code.emit(JvmCode.ACONST_NULL).store(site.type, site.results[i]);
                        }
                    }
                }
            }
        }
    }

    /**
     * Find the property of a receiver by its layout, or else with the cache.
     *
     * @param receiver
     *            the variable with the receiver
     * @param result
     *            the variable for what the site finds
     * @param search
     *            generates the code that uses the cache
     */
    void find(int index, int receiver, int result, Runnable search) {
        Site site = sites[index];
        if (site == null) {
            // The step has a function, and not a name.
            search.run();
            return;
        }
        JvmCode.Label found = new JvmCode.Label();
        for (int i = 0; i < site.layouts.length; i++) {
            CachedLayout layout = site.layouts[i];
            pushLayout(receiver, layout);
            if (!layout.inherited()) {
                code.push(layout.offset()).invoke(READ).store(JSValue.class, result);
                code.load(JSValue.class, result).jump(JvmCode.IFNONNULL, found);
                continue;
            }
            code.load(JSObject.class, site.prototypes[i]).invoke(INHERITS);
            if (site.type == null) {
                code.jump(JvmCode.IFNE, found);
                continue;
            }
            JvmCode.Label next = new JvmCode.Label();
            code.jump(JvmCode.IFEQ, next);
            code.load(site.type, site.results[i]).store(site.type, result).jump(JvmCode.GOTO, found);
            code.bind(next);
        }
        for (int i = 0; i < site.layouts.length; i++) {
            if (site.layouts[i].inherited()) {
                int prototype = site.prototypes[i];
                int inherited = site.results[i];
                JvmCode.Label next = new JvmCode.Label();
                code.load(JSObject.class, prototype).jump(JvmCode.IFNONNULL, next);
                pushLayout(receiver, site.layouts[i]);
                code.invoke(IS_HEIR);
                outside.accept(JvmCode.IFNE, () -> {
                    search.run();
                    code.load(JSValue.class, receiver).invoke(PROTOTYPE_OF).store(JSObject.class, prototype);
                    if (site.type != null) {
                        code.load(site.type, result).store(site.type, inherited);
                    }
                });
                code.bind(next);
            }
        }
        search.run();
        if (found.isUsed()) {
            code.bind(found);
        }
    }

    /**
     * Find where an object keeps the property that an assignment replaces.
     *
     * @param global
     *            the variable with the global object, which has no such property
     */
    void findSlot(int index, int receiver, int global, int slot, JvmCode.Label found) {
        for (CachedLayout layout : sites[index].layouts) {
            JvmCode.Label next = new JvmCode.Label();
            code.load(JSValue.class, receiver).push(layout.shape(), JSShape.class).push(layout.version());
            code.load(JSObject.class, global).invoke(REPLACES).jump(JvmCode.IFEQ, next);
            code.push(layout.offset()).store(int.class, slot).jump(JvmCode.GOTO, found);
            code.bind(next);
        }
    }

    private void pushLayout(int receiver, CachedLayout layout) {
        code.load(JSValue.class, receiver).push(layout.type(), Class.class).push(layout.shape(), JSShape.class)
                .push(layout.version());
    }

    /** One step, with the variables for what the receivers of each layout inherit. */
    private static final class Site {
        final CachedLayout[] layouts;
        /** The prototype of the receivers that have inherited something in this batch. */
        final int[] prototypes;
        /** What they inherit. */
        final int[] results;
        /** The type of what the site finds, or null if it only matters that it does. */
        final Class<?> type;

        Site(Class<?> type, List<CachedLayout> layouts) {
            this.type = type;
            this.layouts = layouts.toArray(CachedLayout[]::new);
            prototypes = new int[layouts.size()];
            results = new int[layouts.size()];
        }
    }
}
