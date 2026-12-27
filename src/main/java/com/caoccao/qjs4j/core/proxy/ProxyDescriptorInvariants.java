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

package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;

/** Restrictions shared by the defineProperty and getOwnPropertyDescriptor proxy traps. */
public final class ProxyDescriptorInvariants {
    private ProxyDescriptorInvariants() {
    }

    /** A successful delete and a failed has trap both report that an own property is absent. */
    public static boolean canHideProperty(JSContext context, JSObject target, JSPropertyKey key, boolean deleting) {
        JSPropertyDescriptor descriptor = target.getOwnPropertyDescriptor(key);
        if (context.hasPendingException()) {
            return false;
        }
        if (descriptor == null) {
            return true;
        }
        String detail;
        if (!descriptor.isConfigurable()) {
            detail = deleting
                    ? "which is non-configurable in the proxy target"
                    : "which exists in the proxy target as non-configurable";
        } else {
            boolean extensible = target.isExtensible();
            if (context.hasPendingException()) {
                return false;
            }
            if (extensible) {
                return true;
            }
            detail = deleting ? "but the proxy target is non-extensible" : "but the proxy target is not extensible";
        }
        String failure = deleting
                ? "'deleteProperty' on proxy: trap returned truish"
                : "'has' on proxy: trap returned falsish";
        context.throwTypeError(failure + " for property '" + key.toPropertyString() + "' " + detail);
        return false;
    }

    /**
     * Check what the getOwnPropertyDescriptor trap reports about a property.
     *
     * @param context
     *            the context of the running code
     * @param key
     *            the property
     * @param descriptor
     *            the reported descriptor with every field, as CompletePropertyDescriptor leaves it
     * @param current
     *            the property of the target, or null
     * @param extensible
     *            whether the target is extensible
     * @return whether the target allows the report; otherwise a TypeError is pending
     */
    public static boolean canReport(JSContext context, JSPropertyKey key, JSPropertyDescriptor descriptor,
            JSPropertyDescriptor current, boolean extensible) {
        String name = " for property '" + key.toPropertyString() + "' ";
        if (current == null ? !extensible : !compatible(descriptor, current)) {
            return reject(context, "'getOwnPropertyDescriptor' on proxy: trap returned descriptor" + name
                    + "that is incompatible with the existing property in the proxy target");
        }
        if (!descriptor.isConfigurable()) {
            if (current == null || current.isConfigurable()) {
                return reject(context, "'getOwnPropertyDescriptor' on proxy: trap reported non-configurability" + name
                        + "which is either non-existent or configurable in the proxy target");
            }
            if (makesReadOnly(descriptor, current)) {
                return reject(context,
                        "'getOwnPropertyDescriptor' on proxy: trap reported non-configurable and non-writable" + name
                                + "which is non-configurable, writable in the proxy target");
            }
        }
        return true;
    }

    private static boolean compatible(JSPropertyDescriptor descriptor, JSPropertyDescriptor current) {
        if (current.isConfigurable()) {
            return true;
        }
        if (descriptor.hasConfigurable() && descriptor.isConfigurable()
                || descriptor.hasEnumerable() && descriptor.isEnumerable() != current.isEnumerable()) {
            return false;
        }
        boolean accessor = descriptor.hasGetter() || descriptor.hasSetter();
        if (!accessor && !descriptor.isDataDescriptor()) {
            return true;
        }
        if (accessor != (current.hasGetter() || current.hasSetter())) {
            return false;
        }
        if (accessor) {
            return (!descriptor.hasGetter() || JSObject.sameValue(descriptor.getGetter(), current.getGetter()))
                    && (!descriptor.hasSetter() || JSObject.sameValue(descriptor.getSetter(), current.getSetter()));
        }
        return current.isWritable() || ((!descriptor.hasWritable() || !descriptor.isWritable())
                && (!descriptor.hasValue() || JSObject.sameValue(descriptor.getValue(), current.getValue())));
    }

    /** Whether a descriptor is not writable where the property is, although it cannot be configured. */
    private static boolean makesReadOnly(JSPropertyDescriptor descriptor, JSPropertyDescriptor current) {
        return !current.isConfigurable() && current.isDataDescriptor() && current.isWritable()
                && descriptor.hasWritable() && !descriptor.isWritable();
    }

    private static boolean reject(JSContext context, String message) {
        context.throwTypeError(message);
        return false;
    }

    public static boolean validateDefinition(JSContext context, JSPropertyKey key, JSPropertyDescriptor descriptor,
            JSPropertyDescriptor current, boolean extensible) {
        String name = "'" + key.toPropertyString() + "' ";
        if (current == null && !extensible) {
            return reject(context, "'defineProperty' on proxy: trap returned truish for adding property " + name
                    + " to the non-extensible proxy target");
        }
        if (current != null && !compatible(descriptor, current)) {
            return reject(context, "'defineProperty' on proxy: trap returned truish for adding property " + name
                    + " that is incompatible with the existing property in the proxy target");
        }
        if (descriptor.hasConfigurable() && !descriptor.isConfigurable()
                && (current == null || current.isConfigurable())) {
            return reject(context,
                    "'defineProperty' on proxy: trap returned truish for defining non-configurable property " + name
                            + "which is either non-existent or configurable in the proxy target");
        }
        if (current != null && makesReadOnly(descriptor, current)) {
            return reject(context,
                    "'defineProperty' on proxy: trap returned truish for defining non-configurable property " + name
                            + "which cannot be non-writable, unless there exists a corresponding non-configurable, "
                            + "non-writable own property of the target object.");
        }
        return true;
    }
}
