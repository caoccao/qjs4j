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
package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;

/**
 * Tells whether a method that creates another object of the kind of its receiver, such as {@code then} or
 * {@code slice}, gets the intrinsic constructor of the realm from SpeciesConstructor without running script. It can
 * create the object itself then. V8 has the species protectors for this.
 */
public final class SpeciesGuard {
    private final PropertyGuard constructor;
    private final PropertyGuard species;

    /**
     * @param constructor
     *            an intrinsic constructor whose {@code Symbol.species} is the getter of the realm
     * @param prototype
     *            its {@code prototype}
     */
    public SpeciesGuard(JSObject constructor, JSObject prototype) {
        this.constructor = PropertyGuard.ofData(prototype, JSPropertyKey.CONSTRUCTOR);
        species = PropertyGuard.ofGetter(constructor, JSPropertyKey.SYMBOL_SPECIES);
    }

    /** Whether the species of an object is the intrinsic constructor. */
    public boolean covers(JSObject object) {
        return inheritsConstructor(object) && species.isIntact();
    }

    /** Whether an object finds the intrinsic constructor under the name {@code constructor}. */
    public boolean inheritsConstructor(JSObject object) {
        return constructor.isInheritedBy(object);
    }
}
