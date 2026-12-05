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

package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.*;

/**
 * Module namespace exotic-like object for dynamic import(). It enforces non-extensible and non-configurable exported
 * bindings semantics.
 */
public final class JSImportNamespaceObject extends JSModuleNamespace {
    private final Map<String, JSValue> earlyExportBindings;
    private final Set<String> exportNames;
    private boolean finalized;

    public JSImportNamespaceObject(JSContext context) {
        super(context);
        this.earlyExportBindings = new HashMap<>();
        this.exportNames = new HashSet<>();
        this.finalized = false;
        super.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, new JSString("Module"),
                JSPropertyDescriptor.DataState.None);
    }

    public boolean defineExportBinding(JSContext context, JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if (finalized || key == null || !key.isString()) {
            return false;
        }
        boolean defined = super.defineProperty(key, descriptor);
        if (defined) {
            registerExportName(key.asString());
        }
        return defined;
    }

    public boolean defineExportBinding(JSContext context, JSPropertyKey key, JSValue value,
            JSPropertyDescriptor.DataState state) {
        return defineExportBinding(context, key, JSPropertyDescriptor.dataDescriptor(value, state));
    }

    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if (isExportProperty(key)) {
            if (super.hasOwnProperty(key)) {
                return validateExportDefine(key, descriptor);
            }
            if (finalized) {
                return false;
            }
            return super.defineProperty(key, descriptor);
        }
        if (JSPropertyKey.SYMBOL_TO_STRING_TAG.equals(key)) {
            return super.defineProperty(key, descriptor);
        }
        if (!hasOwnProperty(key)) {
            return false;
        }
        return super.defineProperty(key, descriptor);
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        if (isExportProperty(key)) {
            if (throwOnFailure) {
                context.throwTypeError("Cannot delete property '" + key.toPropertyString() + "' of [object Module]");
            }
            return false;
        }
        return super.delete(key, throwOnFailure);
    }

    public void finalizeNamespace() {
        if (!hasOwnProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG)) {
            defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, new JSString("Module"),
                    JSPropertyDescriptor.DataState.None);
        }
        preventExtensions();
        finalized = true;
    }

    public JSValue getEarlyExportBinding(String exportName) {
        if (exportName == null || exportName.isEmpty()) {
            return null;
        }
        return earlyExportBindings.get(exportName);
    }

    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        if (hasDefinedExportProperty(key)) {
            JSValue value = get(key);
            if (context.hasPendingException()) {
                throw new JSException(context.getPendingException());
            }
            return JSPropertyDescriptor.dataDescriptor(value, JSPropertyDescriptor.DataState.EnumerableWritable);
        }
        return super.getOwnPropertyDescriptorRaw(key);
    }

    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        List<JSPropertyKey> keys = super.getOwnPropertyKeys();
        List<JSPropertyKey> stringKeys = new ArrayList<>();
        List<JSPropertyKey> symbolKeys = new ArrayList<>();
        Set<String> seenStringKeys = new HashSet<>();
        for (String exportName : exportNames) {
            if (exportName == null || exportName.isEmpty()) {
                continue;
            }
            JSPropertyKey exportKey = JSPropertyKey.fromString(exportName);
            if (super.hasOwnProperty(exportKey) && seenStringKeys.add(exportName)) {
                stringKeys.add(exportKey);
            }
        }
        for (JSPropertyKey key : keys) {
            if (key.isString()) {
                String keyName = key.asString();
                if (seenStringKeys.add(keyName)) {
                    stringKeys.add(key);
                }
                continue;
            }
            if (key.isSymbol()) {
                symbolKeys.add(key);
            }
        }
        stringKeys.sort(Comparator.comparing(JSPropertyKey::asString));
        List<JSPropertyKey> orderedKeys = new ArrayList<>(stringKeys.size() + symbolKeys.size());
        orderedKeys.addAll(stringKeys);
        orderedKeys.addAll(symbolKeys);
        return orderedKeys;
    }

    private boolean hasDefinedExportProperty(JSPropertyKey key) {
        if (!isExportProperty(key)) {
            return false;
        }
        return super.hasOwnProperty(key);
    }

    public boolean hasDefinedOwnProperty(JSPropertyKey key) {
        return super.hasOwnProperty(key);
    }

    /**
     * Whether this namespace declares an export name.
     *
     * @param exportName
     *            the name
     * @return true when the name is one of this module's exports
     */
    public boolean hasExportName(String exportName) {
        return exportName != null && exportNames.contains(exportName);
    }

    private boolean isExportProperty(JSPropertyKey key) {
        return key != null && key.isString() && exportNames.contains(key.asString());
    }

    public boolean isFinalized() {
        return finalized;
    }

    public void registerExportName(String exportName) {
        if (exportName != null && !exportName.isEmpty()) {
            exportNames.add(exportName);
        }
    }

    public void removeExportBinding(String exportName) {
        if (exportName == null || exportName.isEmpty()) {
            return;
        }
        // An engine-internal fixup — a name found to be ambiguous during linking is withdrawn
        // from the namespace. It must bypass this class's own [[Delete]], which refuses export
        // properties, so the two-argument form is used to keep the super call non-virtual, and it
        // never throws because no script asked for it.
        super.delete(JSPropertyKey.fromString(exportName), false);
        exportNames.remove(exportName);
    }

    public void setEarlyExportBinding(String exportName, JSValue value) {
        if (exportName == null || exportName.isEmpty() || value == null) {
            return;
        }
        earlyExportBindings.put(exportName, value);
    }

    // ES2024 10.4.6.1 [[SetPrototypeOf]]: Uses SetImmutablePrototype semantics.
    @Override
    public SetPrototypeResult setPrototypeChecked(JSObject proto) {
        JSObject currentProto = getPrototype();
        if (proto == currentProto) {
            return SetPrototypeResult.SUCCESS;
        }
        return SetPrototypeResult.NOT_EXTENSIBLE;
    }

    // ES2024 10.4.6.8 [[Set]]: Always returns false for module namespace objects.
    // ES2024 10.4.6.8 [[Set]]: Always returns false for module namespace objects.

    private boolean validateExportDefine(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if (!descriptor.acceptsDataAttributes(JSPropertyDescriptor.DataState.EnumerableWritable)) {
            return false;
        }
        if (descriptor.hasValue()) {
            JSValue currentValue = get(key);
            return sameValue(currentValue, descriptor.getValue());
        }
        return true;
    }

}
