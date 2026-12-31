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

package com.caoccao.qjs4j.builtins.buffer;

import com.caoccao.qjs4j.core.error.BuiltinErrors;

import com.caoccao.qjs4j.core.*;

/**
 * Implementation of DataView.prototype methods. Based on QuickJS DataView semantics.
 */
public final class DataViewPrototype {
    public static final JSNativeCallback GET_BIGINT64 = new DataViewElement.Getter(DataViewElement.BIGINT64);
    public static final JSNativeCallback GET_BIGUINT64 = new DataViewElement.Getter(DataViewElement.BIGUINT64);
    public static final JSNativeCallback GET_FLOAT16 = new DataViewElement.Getter(DataViewElement.FLOAT16);
    public static final JSNativeCallback GET_FLOAT32 = new DataViewElement.Getter(DataViewElement.FLOAT32);
    public static final JSNativeCallback GET_FLOAT64 = new DataViewElement.Getter(DataViewElement.FLOAT64);
    public static final JSNativeCallback GET_INT16 = new DataViewElement.Getter(DataViewElement.INT16);
    public static final JSNativeCallback GET_INT32 = new DataViewElement.Getter(DataViewElement.INT32);
    public static final JSNativeCallback GET_INT8 = new DataViewElement.Getter(DataViewElement.INT8);
    public static final JSNativeCallback GET_UINT16 = new DataViewElement.Getter(DataViewElement.UINT16);
    public static final JSNativeCallback GET_UINT32 = new DataViewElement.Getter(DataViewElement.UINT32);
    public static final JSNativeCallback GET_UINT8 = new DataViewElement.Getter(DataViewElement.UINT8);
    public static final JSNativeCallback SET_BIGINT64 = new DataViewElement.Setter(DataViewElement.BIGINT64);
    public static final JSNativeCallback SET_BIGUINT64 = new DataViewElement.Setter(DataViewElement.BIGUINT64);
    public static final JSNativeCallback SET_FLOAT16 = new DataViewElement.Setter(DataViewElement.FLOAT16);
    public static final JSNativeCallback SET_FLOAT32 = new DataViewElement.Setter(DataViewElement.FLOAT32);
    public static final JSNativeCallback SET_FLOAT64 = new DataViewElement.Setter(DataViewElement.FLOAT64);
    public static final JSNativeCallback SET_INT16 = new DataViewElement.Setter(DataViewElement.INT16);
    public static final JSNativeCallback SET_INT32 = new DataViewElement.Setter(DataViewElement.INT32);
    public static final JSNativeCallback SET_INT8 = new DataViewElement.Setter(DataViewElement.INT8);
    public static final JSNativeCallback SET_UINT16 = new DataViewElement.Setter(DataViewElement.UINT16);
    public static final JSNativeCallback SET_UINT32 = new DataViewElement.Setter(DataViewElement.UINT32);
    public static final JSNativeCallback SET_UINT8 = new DataViewElement.Setter(DataViewElement.UINT8);

    private DataViewPrototype() {
    }

    /**
     * get DataView.prototype.buffer
     */
    public static JSValue getBuffer(JSContext context, JSValue thisArg, JSValue[] args) {
        JSDataView dataView = DataViewElement.requireDataView(context, thisArg, "get DataView.prototype.buffer");
        if (dataView == null) {
            return context.getPendingException();
        }
        return dataView.getBuffer();
    }

    /**
     * get DataView.prototype.byteLength
     */
    public static JSValue getByteLength(JSContext context, JSValue thisArg, JSValue[] args) {
        JSDataView dataView = DataViewElement.requireDataView(context, thisArg, "get DataView.prototype.byteLength");
        if (dataView == null) {
            return context.getPendingException();
        }
        if (dataView.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "get DataView.prototype.byteLength");
        }
        return JSNumber.of(dataView.getByteLength());
    }

    /**
     * get DataView.prototype.byteOffset
     */
    public static JSValue getByteOffset(JSContext context, JSValue thisArg, JSValue[] args) {
        JSDataView dataView = DataViewElement.requireDataView(context, thisArg, "get DataView.prototype.byteOffset");
        if (dataView == null) {
            return context.getPendingException();
        }
        if (dataView.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "get DataView.prototype.byteOffset");
        }
        return JSNumber.of(dataView.getByteOffset());
    }

}
