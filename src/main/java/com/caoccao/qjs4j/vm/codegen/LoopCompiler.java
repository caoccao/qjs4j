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

import com.caoccao.qjs4j.builtins.text.StringPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.core.function.RandomNumbers;
import com.caoccao.qjs4j.core.property.CopyLayout;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.utils.jvm.JvmClass;
import com.caoccao.qjs4j.utils.jvm.JvmCode;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.loop.Addition;
import com.caoccao.qjs4j.vm.loop.ArrayOperation;
import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.ClosureCreation;
import com.caoccao.qjs4j.vm.loop.CollectionStep;
import com.caoccao.qjs4j.vm.loop.CopyCreation;
import com.caoccao.qjs4j.vm.loop.Creation;
import com.caoccao.qjs4j.vm.loop.FunctionCheck;
import com.caoccao.qjs4j.vm.loop.LoopNest;
import com.caoccao.qjs4j.vm.loop.PrivateField;
import com.caoccao.qjs4j.vm.loop.UndoLog;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.OpcodeHandler;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Turns the steps of a hot plan into JVM bytecode. A {@link ValueLoop} spends most of its time on reading a step,
 * finding its operation and moving values between arrays. In the generated method a register is a local variable, a
 * jump is a jump, and what a step refers to is a constant. HotSpot compiles the method like any other one, with a
 * profile of its own for each plan. V8 generates machine code from its bytecode for the same reasons.
 * <p>
 * Each step becomes a few instructions, one step after another, like in the baseline compiler of V8. Everything that
 * takes more than that is a call of the method that the interpreter of the steps calls, too. HotSpot inlines those and
 * does all of the optimization.
 * <p>
 * The class is hidden, so it goes away together with the plan. It refers to the caches of the plan, but not to an
 * object of a script.
 */
final class LoopCompiler implements StepOperands {
    private static final JvmClass.Member ACCEPTS_ARGUMENT = JvmClass.Member
            .staticMethod(JSNativeCallback.Primitive.class, "accepts", boolean.class, JSValue.class);
    private static final JvmClass.Member ACCEPTS_ELEMENT = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "acceptsElement", boolean.class, JSValue.class, double.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member ACCEPTS_ITEM = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "acceptsItem", boolean.class, JSNativeCallback.Write.class, JSValue.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member ACCEPTS_NUMBER = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "acceptsNumber", boolean.class, NumberStore.class, JSValue.class, double.class, JSObject.class);
    private static final JvmClass.Member APPEND_NUMBER = JvmClass.Member.staticMethod(GeneralValueLoop.class, "append",
            boolean.class, JSValue.class, double.class);
    private static final JvmClass.Member APPEND_VALUE = JvmClass.Member.staticMethod(GeneralValueLoop.class, "append",
            boolean.class, JSValue.class, JSValue.class);
    /** The slot of the parameter, behind the one of the instance. */
    private static final int BATCH = 1;
    private static final JvmClass.Member BITS_OF_DOUBLE = JvmClass.Member.staticMethod(Double.class,
            "doubleToRawLongBits", long.class, double.class);
    private static final JvmClass.Member CALL = JvmClass.Member.method(JSNativeCallback.class, "call", JSValue.class,
            JSContext.class, JSValue.class, JSValue[].class);
    private static final JvmClass.Member CAPTURED_THIS = JvmClass.Member.method(JSBytecodeFunction.class,
            "getCapturedThisArg", JSValue.class);
    private static final JvmClass.Member CAPTURES = JvmClass.Member.method(JSBytecodeFunction.class, "getVarRefs",
            VarRef[].class);
    private static final JvmClass.Member CHECK_INTERRUPT = JvmClass.Member.method(VirtualMachine.class,
            "checkExecutionInterrupt", void.class);
    private static final JvmClass.Member CLEAR_PENDING_EXCEPTION = JvmClass.Member.method(JSContext.class,
            "clearPendingException", void.class);
    private static final JvmClass.Member COLLECT_NUMBER = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "collect", boolean.class, JSValue.class, double.class);
    private static final JvmClass.Member COLLECT_VALUE = JvmClass.Member.staticMethod(GeneralValueLoop.class, "collect",
            boolean.class, JSValue.class, JSValue.class);
    static final JvmClass.Member COMPUTE_METHOD = JvmClass.Member.method(NumberMethod.Operation.class, "compute",
            double.class, JSValue.class, double.class);
    private static final JvmClass.Member COMPUTED = JvmClass.Member.staticMethod(ValueLoop.class, "computed",
            JSValue.class, JSValue.class, JSValue.class);
    private static final JvmClass.Member CONTEXT = JvmClass.Member.field(VirtualMachine.class, "context",
            JSContext.class);
    private static final JvmClass.Member COPY_CLOSURE = JvmClass.Member.method(JSBytecodeFunction.class, "copyClosure",
            JSBytecodeFunction.class, VarRef[].class, JSValue.class);
    private static final JvmClass.Member COUNT = JvmClass.Member.field(ValueLoop.Batch.class, "count", int.class);
    private static final JvmClass.Member CREATE_COPY = JvmClass.Member.method(CopyCreation.class, "create",
            JSValue.class, JSContext.class, JSShape.class, JSValue[].class);
    private static final JvmClass.Member CREATE_NUMBERS = JvmClass.Member.method(Creation.class, "create",
            JSValue.class, JSContext.class, double[].class);
    private static final JvmClass.Member CREATE_VALUES = JvmClass.Member.method(Creation.class, "create", JSValue.class,
            JSContext.class, JSValue.class, JSValue[].class);
    private static final JvmClass.Member CURSOR_ADVANCE = JvmClass.Member.staticMethod(JSCollectionCursor.class,
            "advance", boolean.class, JSValue.class, int.class);
    private static final JvmClass.Member CURSOR_KEY = JvmClass.Member.staticMethod(JSCollectionCursor.class, "key",
            JSValue.class, JSValue.class);
    private static final JvmClass.Member CURSOR_VALUE = JvmClass.Member.staticMethod(JSCollectionCursor.class, "value",
            JSValue.class, JSValue.class);
    private static final JvmClass.Member ELEMENT = JvmClass.Member.staticMethod(ValueLoop.class, "element",
            JSValue.class, JSValue.class, double.class);
    private static final JvmClass.Member ELEMENT_AT = JvmClass.Member.staticMethod(ValueLoop.class, "element",
            JSValue.class, JSValue.class, int.class);
    private static final JvmClass.Member ELEMENT_NUMBER = JvmClass.Member.staticMethod(ValueLoop.class, "elementNumber",
            double.class, JSValue.class, double.class);
    private static final JvmClass.Member ELEMENT_NUMBER_AT = JvmClass.Member.staticMethod(ValueLoop.class,
            "elementNumber", double.class, JSValue.class, int.class);
    private static final JvmClass.Member EVALUATE_NUMBERS = JvmClass.Member.method(JSNativeCallback.Pure.class,
            "evaluate", JSValue.class, JSContext.class, JSValue.class, int.class, double.class, double.class);
    private static final JvmClass.Member EVALUATE_VALUES = JvmClass.Member.method(JSNativeCallback.Pure.class,
            "evaluate", JSValue.class, JSContext.class, JSValue.class, int.class, JSValue.class, JSValue.class);
    private static final JvmClass.Member FAILED = JvmClass.Member.field(ValueLoop.Batch.class, "failed", boolean.class);
    private static final JvmClass.Member FIND_PRIVATE_SLOT = JvmClass.Member.method(PrivateField.class, "findSlot",
            int.class, JSValue.class);
    private static final JvmClass.Member FIND_SLOT = JvmClass.Member.staticMethod(GeneralValueLoop.class, "findSlot",
            int.class, JSPropertyCache.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member FINDS_STORE = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "findsStore", boolean.class, JSContext.class, JSPropertyCache.class, JSNativeCallback.Write.class,
            JSValue.class);
    private static final JvmClass.Member FLUSH_COLUMN = JvmClass.Member.method(FieldColumn.class, "flush", void.class,
            JSValue.class, double[].class, int.class);
    private static final JvmClass.Member GET_FIELD = JvmClass.Member.method(JSPropertyCache.class, "get", JSValue.class,
            JSContext.class, JSValue.class);
    private static final JvmClass.Member GET_FIRST = JvmClass.Member.method(RandomNumbers.class, "getFirst",
            long.class);
    private static final JvmClass.Member GET_GLOBAL = JvmClass.Member.method(JSContext.class, "getGlobalObject",
            JSObject.class);
    private static final JvmClass.Member GET_NUMBER = JvmClass.Member.staticMethod(JSTypedArray.class, "getNumber",
            double.class, JSValue.class, Class.class, int.class);
    private static final JvmClass.Member GET_REFERENCE = JvmClass.Member.staticMethod(JSArray.class, "getReference",
            JSValue.class, JSValue.class, int.class);
    private static final JvmClass.Member GET_REFERENCE_ELEMENT = JvmClass.Member.staticMethod(JSObject.class,
            "getReferenceElement", JSValue.class, JSValue.class, int.class);
    private static final JvmClass.Member GET_SECOND = JvmClass.Member.method(RandomNumbers.class, "getSecond",
            long.class);
    private static final JvmClass.Member GET_UNBOXED = JvmClass.Member.staticMethod(JSArray.class, "getUnboxed",
            double.class, JSValue.class, int.class);
    private static final JvmClass.Member GET_UNBOXED_ELEMENT = JvmClass.Member.staticMethod(JSObject.class,
            "getUnboxedElement", double.class, JSValue.class, int.class);
    private static final JvmClass.Member HAS_INTRINSIC_ITERATION = JvmClass.Member.staticMethod(ArrayOperation.class,
            "hasIntrinsicIteration", boolean.class, JSContext.class, JSValue.class);
    private static final JvmClass.Member HAS_PENDING_EXCEPTION = JvmClass.Member.method(JSContext.class,
            "hasPendingException", boolean.class);
    private static final JvmClass.Member HAS_SHAPE = JvmClass.Member.staticMethod(CopyLayout.class, "matches",
            boolean.class, JSValue.class, JSShape.class, int.class);
    private static final JvmClass.Member INEXACT = JvmClass.Member.field(ValueLoop.Batch.class, "inexact",
            boolean.class);
    private static final JvmClass.Member INT32 = JvmClass.Member.staticMethod(Interpreter.class, "int32", int.class,
            double.class);
    private static final JvmClass.Member INTEGER_LENGTH = JvmClass.Member.staticMethod(StringLengths.class, "integer",
            int.class, int.class);
    private static final JvmClass.Member INTERRUPT_COUNTER = JvmClass.Member.field(VirtualMachine.class,
            "interruptCounter", int.class);
    private static final JvmClass.Member IS_EMPTY = JvmClass.Member.staticMethod(CopyLayout.class, "isEmpty",
            boolean.class, JSValue.class);
    private static final JvmClass.Member IS_INT32 = JvmClass.Member.staticMethod(ValueLoop.class, "isInt32",
            boolean.class, double.class);
    private static final JvmClass.Member IS_INTEGER = JvmClass.Member.staticMethod(ValueLoop.class, "isInteger",
            boolean.class, double.class, double.class);
    private static final JvmClass.Member IS_NONZERO = JvmClass.Member.staticMethod(BranchingValueLoop.class,
            "isNonzero", boolean.class, double.class);
    private static final JvmClass.Member IS_NULLISH = JvmClass.Member.staticMethod(JSTypeChecking.class, "isNullish",
            boolean.class, JSValue.class);
    private static final JvmClass.Member IS_SAME_TEXT = JvmClass.Member.staticMethod(JSString.class, "isSameText",
            boolean.class, JSValue.class, JSString.class);
    private static final JvmClass.Member IS_TRUTHY = JvmClass.Member.staticMethod(Interpreter.class, "truthy",
            boolean.class, JSStackValue.class);
    private static final JvmClass.Member IS_UNDETECTABLE = JvmClass.Member.staticMethod(BranchingValueLoop.class,
            "isUndetectable", boolean.class, JSValue.class);
    private static final JvmClass.Member ITEM = JvmClass.Member.staticMethod(ArrayOperation.class, "item",
            JSValue.class, JSValue.class, int.class);
    private static final JvmClass.Member ITEM_NUMBER = JvmClass.Member.staticMethod(ArrayOperation.class, "itemNumber",
            double.class, JSValue.class, int.class);
    private static final JvmClass.Member ITEM_NUMBERS = JvmClass.Member.field(ValueLoop.Batch.class, "itemNumbers",
            double[].class);
    private static final JvmClass.Member ITEMS = JvmClass.Member.field(ValueLoop.Batch.class, "items",
            JSIterator.Ahead.class);
    private static final JvmClass.Member ITEMS_FIRST = JvmClass.Member.method(JSIterator.Ahead.class, "values",
            JSValue[].class);
    private static final JvmClass.Member ITEMS_SECOND = JvmClass.Member.method(JSIterator.Ahead.class, "seconds",
            JSValue[].class);
    private static final JvmClass.Member KEEP_MATCHES = JvmClass.Member.method(ValueLoop.Batch.class, "keepMatches",
            void.class);
    private static final JvmClass.Member LENGTH = JvmClass.Member.staticMethod(ValueLoop.class, "length", JSValue.class,
            JSValue.class);
    private static final JvmClass.Member LENGTH_OF = JvmClass.Member.staticMethod(ValueLoop.class, "lengthOf",
            long.class, JSValue.class);
    private static final JvmClass.Member LIMIT = JvmClass.Member.field(ValueLoop.Batch.class, "limit", int.class);
    private static final JvmClass.Member LINK = JvmClass.Member.staticMethod(GeneralValueLoop.class, "link", void.class,
            JSValue.class, JSValue.class);
    private static final JvmClass.Member LOAD_COLUMN = JvmClass.Member.method(FieldColumn.class, "load", double[].class,
            JSValue.class, JSObject.class);
    private static final JvmClass.Member LOAD_FIELDS = JvmClass.Member.method(IntegerFields.class, "load", int[].class,
            JSValue.class, JSContext.class);
    private static final JvmClass.Member LOG = JvmClass.Member.field(ValueLoop.Batch.class, "log", UndoLog.class);
    private static final JvmClass.Member LOG_CHANGE = JvmClass.Member.method(UndoLog.class, "change", JSValue.class,
            JSNativeCallback.Change.class, JSContext.class, JSValue.class, int.class, JSValue.class, JSValue.class,
            JSObject.class);
    private static final JvmClass.Member LOG_COMMIT = JvmClass.Member.method(UndoLog.class, "commit", void.class);
    private static final JvmClass.Member LOG_ELEMENT = JvmClass.Member.method(UndoLog.class, "putElement",
            boolean.class, JSValue.class, double.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member LOG_ITEM = JvmClass.Member.method(UndoLog.class, "putItem", boolean.class,
            JSNativeCallback.Write.class, JSValue.class, JSValue.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member LOG_NAMED = JvmClass.Member.method(UndoLog.class, "putNamed", boolean.class,
            JSValue.class, JSValue.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member LOG_NUMBER = JvmClass.Member.method(UndoLog.class, "putElement", boolean.class,
            JSValue.class, double.class, double.class, JSObject.class);
    private static final JvmClass.Member LOG_STORE = JvmClass.Member.method(UndoLog.class, "putNumber", boolean.class,
            NumberStore.class, JSValue.class, double.class, double.class, JSObject.class);
    private static final JvmClass.Member LOG_VALUE = JvmClass.Member.method(UndoLog.class, "replace", void.class,
            JSValue.class, int.class, JSValue.class);
    /** HotSpot does not compile a method with more bytes than this. */
    private static final int MAX_CODE_SIZE = 8000;
    /**
     * The most properties or captured variables to copy with individual instructions. For larger layouts, leave the
     * array copy to the creation step and keep the generated method small enough for C2.
     */
    private static final int MAX_COPIED = 12;
    /**
     * HotSpot does not inline a method with more bytes than this. The code of a loop has to be compiled on its own. As
     * a part of its caller, which happens if a program only has one hot loop, C2 arranges the loop in a way that can
     * take twice as long. Shorter code gets instructions without effect, in a place that is hardly ever reached.
     */
    private static final int MAX_INLINED_SIZE = 325;
    private static final String NAME = LoopCompiler.class.getPackageName().replace('.', '/') + "/GeneratedLoop";
    private static final JvmClass.Member NEW_VARIABLE = JvmClass.Member.staticMethod(ClosureCreation.class, "variable",
            VarRef.class, JSValue.class);
    private static final JvmClass.Member NUMBER_LENGTH = JvmClass.Member.staticMethod(StringLengths.class, "number",
            int.class, double.class);
    private static final JvmClass.Member NUMBER_OF = JvmClass.Member.staticMethod(JSNumber.class, "of", JSNumber.class,
            double.class);
    private static final JvmClass.Member NUMBER_OF_INT = JvmClass.Member.staticMethod(JSNumber.class, "of",
            JSNumber.class, int.class);
    private static final JvmClass.Member NUMBER_VALUE = JvmClass.Member.method(JSNumber.class, "value", double.class);
    private static final JvmClass.Member NUMBERS = JvmClass.Member.field(ValueLoop.Batch.class, "numbers",
            double[].class);
    private static final JvmClass.Member OVERLAPS = JvmClass.Member.staticMethod(JSTypedArray.class, "overlaps",
            boolean.class, JSValue.class, JSValue.class);
    private static final JvmClass.Member OWN_ELEMENT = JvmClass.Member.staticMethod(ValueLoop.class, "ownElement",
            JSValue.class, JSValue.class, double.class);
    private static final JvmClass.Member PASSES = JvmClass.Member.field(ValueLoop.Batch.class, "passes", int.class);
    private static final JvmClass.Member PLACE = JvmClass.Member.field(ValueLoop.Batch.class, "place", int.class);
    private static final JvmClass.Member POSITION = JvmClass.Member.field(ValueLoop.Batch.class, "position", int.class);
    private static final JvmClass.Member PREPARE_STORE = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "prepareStore", int.class, JSNativeCallback.Write.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member PUT_ELEMENT = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "putElement", void.class, JSValue.class, double.class, JSValue.class);
    private static final JvmClass.Member PUT_ITEM = JvmClass.Member.staticMethod(GeneralValueLoop.class, "putItem",
            void.class, JSContext.class, JSNativeCallback.Write.class, JSValue.class, JSValue.class, JSValue.class);
    private static final JvmClass.Member PUT_NUMBER = JvmClass.Member.staticMethod(GeneralValueLoop.class, "putElement",
            void.class, JSValue.class, double.class, double.class);
    private static final JvmClass.Member PUT_PREPARED_NUMBER = JvmClass.Member.method(
            JSNativeCallback.PreparedStore.class, "putPrepared", boolean.class, JSValue.class, int.class, double.class);
    private static final JvmClass.Member PUT_PREPARED_VALUE = JvmClass.Member.method(
            JSNativeCallback.PreparedStore.class, "putPrepared", boolean.class, JSValue.class, int.class,
            JSValue.class);
    private static final JvmClass.Member READ_SLOT = JvmClass.Member.staticMethod(CopyLayout.class, "read",
            JSValue.class, JSValue.class, int.class);
    private static final JvmClass.Member REMAINDER = JvmClass.Member.staticMethod(LoopCompiler.class, "remainder",
            double.class, double.class, double.class);
    private static final JvmClass.Member REPEATS = JvmClass.Member.field(ValueLoop.Batch.class, "repeats", int.class);
    private static final JvmClass.Member REPLACE = JvmClass.Member.staticMethod(GeneralValueLoop.class, "replace",
            void.class, JSValue.class, int.class, JSValue.class);
    private static final JvmClass.Member REPLACE_NUMBER = JvmClass.Member.staticMethod(JSObject.class, "replaceElement",
            boolean.class, JSValue.class, int.class, double.class);
    private static final JvmClass.Member REPLACE_REFERENCE = JvmClass.Member.staticMethod(JSObject.class,
            "replaceElement", boolean.class, JSValue.class, int.class, JSValue.class);
    private static final JvmClass.Member RESERVE = JvmClass.Member.field(ValueLoop.Batch.class, "reserve", int.class);
    private static final JvmClass.Member RESOLVE_CALLEE = JvmClass.Member.staticMethod(LoopCompiler.class, "resolve",
            JSNativeCallback.Pure.class, JSContext.class, JSValue.class);
    private static final JvmClass.Member RESOLVE_METHOD = JvmClass.Member.staticMethod(LoopCompiler.class, "resolve",
            JSNativeCallback.Pure.class, JSContext.class, JSPropertyCache.class, JSValue.class,
            JSNativeCallback.Contract.class);
    private static final JvmClass.Member RESTORE = JvmClass.Member.method(RandomNumbers.class, "restore", void.class,
            long.class, long.class);
    private static final JvmClass.Member RUN = JvmClass.Member.method(CompiledLoop.class, "run", boolean.class,
            ValueLoop.Batch.class);
    private static final JvmClass.Member RUNS_HOST_CODE = JvmClass.Member.staticMethod(BranchingValueLoop.class,
            "runsHostCode", boolean.class, JSValue.class, JSValue.class);
    private static final JvmClass.Member SHARES_ELEMENTS = JvmClass.Member.staticMethod(JSTypedArray.class,
            "sharesElements", boolean.class, JSValue.class, JSValue.class);
    private static final JvmClass.Member SOURCE = JvmClass.Member.field(ValueLoop.Batch.class, "source",
            JSObject.class);
    static final JvmClass.Member STORE_NUMBER = JvmClass.Member.method(NumberStore.class, "store", void.class,
            JSValue.class, double.class, double.class);
    private static final JvmClass.Member STRICT_EQUALS = JvmClass.Member.staticMethod(Interpreter.class, "strictEquals",
            boolean.class, JSStackValue.class, JSStackValue.class);
    private static final JvmClass.Member STRING_BOUNDS = JvmClass.Member.method(StringPrototype.Range.class, "bounds",
            long.class, long.class, long.class, long.class);
    private static final JvmClass.Member STRING_CHARACTER = JvmClass.Member.staticMethod(StringRanges.class,
            "character", JSValue.class, StringPrototype.CharacterAt.class, JSString.class, long.class, long.class);
    private static final JvmClass.Member STRING_CODE = JvmClass.Member.staticMethod(StringRanges.class, "code",
            double.class, StringPrototype.CharacterAt.class, JSString.class, long.class, long.class);
    private static final JvmClass.Member STRING_ELEMENT = JvmClass.Member.staticMethod(StringRanges.class, "element",
            JSValue.class, JSString.class, long.class, int.class);
    private static final JvmClass.Member STRING_LENGTH = JvmClass.Member.method(JSString.class, "length", int.class);
    private static final JvmClass.Member TO_BOOLEAN = JvmClass.Member.staticMethod(JSBoolean.class, "valueOf",
            JSBoolean.class, boolean.class);
    private static final JvmClass.Member TRY_PUT_ITEM = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "tryPutItem", boolean.class, JSNativeCallback.Write.class, JSValue.class, JSValue.class, JSValue.class,
            JSObject.class);
    private static final JvmClass.Member TRY_PUT_NUMBER = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "tryPutNumber", boolean.class, JSValue.class, int.class, double.class, JSObject.class);
    private static final JvmClass.Member TRY_PUT_NUMERIC_ITEM = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "tryPutItem", boolean.class, JSNativeCallback.Write.class, JSValue.class, double.class, JSObject.class);
    private static final JvmClass.Member TRY_PUT_REFERENCE = JvmClass.Member.staticMethod(GeneralValueLoop.class,
            "tryPutReference", boolean.class, JSValue.class, int.class, JSValue.class, JSObject.class);
    private static final JvmClass.Member TRY_PUT_TYPED = JvmClass.Member.staticMethod(JSTypedArray.class,
            "tryPutNumber", boolean.class, JSValue.class, Class.class, int.class, double.class);
    private static final JvmClass.Member TYPE_OF = JvmClass.Member.staticMethod(JSTypeChecking.class, "typeof",
            String.class, JSValue.class);
    private static final JvmClass.Member TYPE_OF_STRING = JvmClass.Member.staticMethod(OpcodeHandler.class,
            "typeofString", JSString.class, String.class);
    private static final int UNUSED = -1;
    private static final JvmClass.Member VALUE_LENGTH = JvmClass.Member.staticMethod(StringLengths.class, "value",
            int.class, JSValue.class);
    private static final JvmClass.Member VALUES = JvmClass.Member.field(ValueLoop.Batch.class, "values",
            JSValue[].class);
    private static final JvmClass.Member VM = JvmClass.Member.field(ValueLoop.Batch.class, "virtualMachine",
            VirtualMachine.class);

    private int budget;
    /** The slot in which each call keeps its target for the rest of the batch. */
    private final int[] callees;
    /** The slot with the last function or store receiver that passed the check of a step, or -1. */
    private final int[] checked;
    private final JvmCode code;
    private final FieldColumn column;
    private int columnValues;
    /** Whether to generate less code, which takes longer for the properties of objects and for calls. */
    private final boolean compact;
    private int condition;
    private int context;
    private int count;
    /** The sums that the operation which reads them computes, by their register. */
    private final Map<Integer, ValueLoop.Step> deferred = new HashMap<>();
    /** The elements whose field in the column has changed in this batch. */
    private int dirty;
    /** Where a nest goes when no pass is left. */
    private final JvmCode.Label exhausted = new JvmCode.Label();
    /** Where an iteration goes that the interpreter has to repeat. */
    private final JvmCode.Label failure = new JvmCode.Label();
    private int fieldValues;
    private final Flow flow;
    private final NumberForms forms;
    private final RandomNumbers generator;
    /** The two halves of the state that the generator of random numbers has after the completed iterations. */
    private int generatorFirst;
    private int generatorSecond;
    private int global;
    /**
     * The slot with the last header of a nest that the batch has come to, as {@link ValueLoop.Batch#place} has it.
     */
    private int header;
    /** The slot for the index of an element. */
    private int index;
    /** Where an iteration goes in which a number is not the integer that it has to be. */
    private final JvmCode.Label inexact = new JvmCode.Label();
    private final IntegerFields integerFields;
    private int itemNumbers;
    private int items;
    /** The registers that hold an array which this iteration has checked for {@link #ITEM}. */
    private final BitSet iterable = new BitSet();
    /** The slot with the passes that were left there, or -1 if they do not change until the next header. */
    private int kept;
    private int length;
    /** The slot with the {@link UndoLog} of a nest, or -1 if its stores wait. */
    private int log = UNUSED;
    /** Where a batch goes if a variable does not hold an integer. */
    private final JvmCode.Label mismatch = new JvmCode.Label();
    /** The nest that the plan is one of, or null. */
    private final LoopNest nest;
    private int number;
    /** The slot with the number of each register, or -1. */
    private final int[] numbers;
    private int numbersArray;
    /** Generates what a batch does only once in some place, by the number that {@link #place} then holds. */
    private final List<Runnable> outside = new ArrayList<>();
    /** Where the loop ends to go on with one of them. */
    private final List<JvmCode.Label> outsideLabels = new ArrayList<>();
    /** The slot with the passes through the headers of a nest that are left. */
    private int passes;
    /**
     * The slot that tells whether a store waits to be made, or -1. For a property or prepared store it holds the slot.
     */
    private final int[] pending;
    private int place;
    private final ValueLoop plan;
    /** Whether a step can charge the interrupt counter, which has to be as before if an iteration fails. */
    private final boolean polls;
    private int position;
    private final PropertySites properties;
    /** The slot that tells whether the batch has looked for the targets that stay the same. */
    private final JSContext realm;
    private int resolved;
    private int result;
    /** Where a nest goes on after each of them. */
    private final List<JvmCode.Label> returns = new ArrayList<>();
    /** What the registers held when the plan became hot. It only tells which way to do something is worth trying. */
    private final JSValue[] samples;
    /** Where a call of a function that has set an exception jumps to. */
    private final JvmCode.Label scriptError = new JvmCode.Label();
    private int secondItems;
    private int source;
    private final boolean specialize;
    private final ValueLoop.Step[] steps;
    /** The value slots that hold only a string length. */
    private final BitSet stringLengths;
    private final StringRanges stringRanges;
    private StringRun strings;
    /** The slot with the integer that a deferred sum gives, by its register, or -1. */
    private final int[] sums;
    private int target;
    /** Where the loop ends to find the targets that stay the same, or null as long as no call needs that. */
    private JvmCode.Label targets;
    /** A slot for each term of a sum. */
    private final int[] terms = newSlots(NumberForms.MAX_TERMS);
    /** The slot with what has ended the batch of a nest. */
    private int thrown;
    /** The handler of the exceptions that such a call throws for the script. */
    private final JvmCode.Label thrownError = new JvmCode.Label();
    private final JvmClass type = new JvmClass(NAME, CompiledLoop.class);
    /** The slot with the reference or string length of each register, or -1. */
    private final int[] values;
    private int valuesArray;
    private int virtualMachine;
    /** The registers whose reference the steps of an iteration set. */
    private final BitSet written = new BitSet();

    private LoopCompiler(ValueLoop plan, ValueLoop.Batch batch, JSValue[] samples, boolean integers, boolean compact) {
        this.plan = plan;
        this.compact = compact;
        this.samples = samples;
        realm = batch.virtualMachine.context;
        steps = plan.steps;
        generator = plan instanceof GeneralValueLoop loop ? loop.generator : null;
        nest = plan instanceof LoopNest loop ? loop : null;
        polls = nest == null || Arrays.stream(steps).anyMatch(step -> step.opcode() == GeneralValueLoop.PUT_ITEM
                || step.opcode() == ValueLoop.CALL && step.intrinsic() == null);
        code = new JvmCode(type);
        flow = new Flow(steps);
        specialize = integers && !compact;
        column = specialize ? FieldColumn.select(plan, flow, samples, realm.getGlobalObject()) : null;
        boolean temporaries = nest == null && !compact && plan.moves.length == 0;
        stringLengths = temporaries ? StringLengths.select(plan) : null;
        stringRanges = temporaries ? StringRanges.select(plan, realm, samples) : null;
        integerFields = specialize ? IntegerFields.select(plan, samples, realm) : null;
        forms = new NumberForms(plan, flow, samples, batch.itemNumbers, integers, integerFields != null);
        numbers = newSlots(plan.numbers.length);
        values = newSlots(plan.numbers.length);
        callees = newSlots(steps.length);
        checked = newSlots(steps.length);
        pending = newSlots(steps.length);
        sums = newSlots(plan.numbers.length);
        properties = new PropertySites(code, steps, compact || integerFields != null, this::jumpOutside);
    }

    private void bindUsed(JvmCode.Label label) {
        if (label.isUsed()) {
            code.bind(label);
        }
    }

    /** Push a new reference to the number of a register. */
    private JvmCode box(int register) {
        return forms.typeOf(register) == int.class
                ? number(register, int.class).invoke(NUMBER_OF_INT)
                : number(register).invoke(NUMBER_OF);
    }

    /** Supply the first argument of a store that needs a reference. */
    private void boxedItem(ValueLoop.Step step) {
        if (step.unboxed()) {
            box(step.right());
        } else {
            value(step.right());
        }
    }

    /** Jump if a test has an outcome. */
    private void branch(int test, int left, int right, boolean expected, JvmCode.Label target) {
        switch (test) {
            case BranchingValueLoop.EQUAL, BranchingValueLoop.LESS, BranchingValueLoop.LESS_EQUAL -> {
                Class<?> type = widest(forms.typeOf(left), forms.typeOf(right));
                number(left, type);
                number(right, type);
                boolean less = test == BranchingValueLoop.LESS;
                if (type == int.class) {
                    code.jump(test == BranchingValueLoop.EQUAL
                            ? expected ? JvmCode.IF_ICMPEQ : JvmCode.IF_ICMPNE
                            : expected
                                    ? less ? JvmCode.IF_ICMPLT : JvmCode.IF_ICMPLE
                                    : less ? JvmCode.IF_ICMPGE : JvmCode.IF_ICMPGT,
                            target);
                    return;
                }
                // A comparison with NaN is false.
                code.emit(type == long.class ? JvmCode.LCMP : JvmCode.DCMPG);
                code.jump(
                        test == BranchingValueLoop.EQUAL
                                ? expected ? JvmCode.IFEQ : JvmCode.IFNE
                                : expected ? less ? JvmCode.IFLT : JvmCode.IFLE : less ? JvmCode.IFGE : JvmCode.IFGT,
                        target);
            }
            default -> {
                switch (test) {
                    case BranchingValueLoop.NONZERO -> {
                        if (forms.typeOf(left) == int.class) {
                            number(left, int.class);
                        } else {
                            number(left).invoke(IS_NONZERO);
                        }
                    }
                    case BranchingValueLoop.NULLISH -> value(left).invoke(IS_NULLISH);
                    case BranchingValueLoop.UNDETECTABLE -> value(left).invoke(IS_UNDETECTABLE);
                    case BranchingValueLoop.SAME -> {
                        JSString text = constantText(right);
                        if (text != null || constantText(left) != null) {
                            value(text != null ? left : right)
                                    .push(text != null ? text : constantText(left), JSString.class)
                                    .invoke(IS_SAME_TEXT);
                            break;
                        }
                        value(left);
                        value(right).invoke(RUNS_HOST_CODE).jump(JvmCode.IFNE, failure);
                        value(left);
                        value(right).invoke(STRICT_EQUALS);
                    }
                    case BranchingValueLoop.TRUTHY -> {
                        value(left).instanceOf(JSBigInt.class).jump(JvmCode.IFNE, failure);
                        value(left).invoke(IS_TRUTHY);
                    }
                    default -> throw new AssertionError(test);
                }
                code.jump(expected ? JvmCode.IFNE : JvmCode.IFEQ, target);
            }
        }
    }

    /** Add, subtract or multiply in the form that holds the exact result. */
    private void calculate(ValueLoop.Step step) {
        Class<?> type = forms.typeOf(step);
        number(step.left(), type);
        number(step.right(), type);
        int form = type == int.class ? 0 : type == long.class ? 1 : 2;
        code.emit(switch (step.opcode()) {
            case ValueLoop.ADD -> new int[]{JvmCode.IADD, JvmCode.LADD, JvmCode.DADD}[form];
            case ValueLoop.MUL -> new int[]{JvmCode.IMUL, JvmCode.LMUL, JvmCode.DMUL}[form];
            default -> new int[]{JvmCode.ISUB, JvmCode.LSUB, JvmCode.DSUB}[form];
        });
        store(type, step.output());
    }

    private void call(int index, ValueLoop.Step step) {
        if (step.intrinsic() == ArrayOperation.ITEM && step.unboxed() && forms.isConstant(step.right())) {
            item(step);
            return;
        }
        if (step.intrinsic() instanceof FunctionCheck) {
            check(index, step);
            return;
        }
        if (step.intrinsic() == CollectionStep.KEY || step.intrinsic() == CollectionStep.VALUE) {
            value(step.left()).invoke(step.intrinsic() == CollectionStep.KEY ? CURSOR_KEY : CURSOR_VALUE);
            keepResult(step, false);
            return;
        }
        if (isNumberMethod(step)) {
            computeMethod(step, (NumberMethod) step.intrinsic());
            return;
        }
        mark(index);
        if (step.intrinsic() instanceof Addition && keepsLength(step.output())) {
            concatenate(step);
            return;
        }
        if (strings != null && strings.handles(step)) {
            strings.add(failure);
            return;
        }
        if (step.contract() == JSNativeCallback.Contract.CHANGING) {
            // Another call of the method can have the same constant.
            code.load(UndoLog.class, log).push(step.intrinsic(), JSNativeCallback.Pure.class)
                    .cast(JSNativeCallback.Change.class).load(JSContext.class, context);
            value(step.left()).push(step.arity());
            value(step.right());
            value(step.second()).load(JSObject.class, source).invoke(LOG_CHANGE).store(JSValue.class, result);
            code.load(JSValue.class, result).jump(JvmCode.IFNULL, failure);
            keepResult(step, true);
            return;
        }
        if (step.intrinsic() instanceof PrivateField) {
            properties.find(index, values[step.left()], result, () -> evaluate(step));
            code.load(JSValue.class, result).jump(JvmCode.IFNULL, failure);
            keepResult(step, true);
            return;
        }
        if (step.intrinsic() == null) {
            findTarget(index, step);
            JSNativeCallback.Pure method = stringRanges == null ? null : stringRanges.method(index, step);
            if (method != null) {
                callString(step, method);
                return;
            }
        }
        JvmCode.Label done = new JvmCode.Label();
        if (findKnown(step) instanceof JSNativeCallback.Primitive function) {
            callPrimitive(step, function, done);
        } else {
            evaluate(step);
        }
        code.load(JSValue.class, result).jump(JvmCode.IFNULL, failure);
        if (step.intrinsic() == null && !(nest != null && findKnown(step) instanceof JSNativeCallback.Primitive)) {
            // The interpreter polls when it calls a native function. A batch of a nest is short enough for the others.
            code.load(VirtualMachine.class, virtualMachine).invoke(CHECK_INTERRUPT);
        }
        keepResult(step, true);
        bindUsed(done);
    }

    /**
     * Call a function that the code knows, as {@link JSNativeCallback.Primitive#evaluate} does. All functions of this
     * kind share that method, so HotSpot often cannot tell which one it calls. The functions share the methods that
     * convert their operands, too. The casts tell HotSpot what these find out, so a loop does not depend on what other
     * calls have passed to them.
     *
     * @param done
     *            where to go on if the step has its result already
     */
    private void callPrimitive(ValueLoop.Step step, JSNativeCallback.Primitive function, JvmCode.Label done) {
        JvmCode.Label other = new JvmCode.Label();
        JvmCode.Label called = new JvmCode.Label();
        if (step.intrinsic() == null) {
            code.load(JSNativeCallback.Pure.class, target).push(function, JSNativeCallback.Pure.class);
            code.jump(JvmCode.IF_ACMPNE, other);
        }
        value(step.left()).instanceOf(function.type()).jump(JvmCode.IFEQ, failure);
        int[] operands = {step.right(), step.second()};
        if (computePrimitive(step, function.numberFunction(), operands, other, done)) {
            code.bind(other);
            evaluate(step);
            return;
        }
        Class<?>[] types = new Class<?>[step.arity()];
        for (int i = 0; i < types.length && !step.unboxed(); i++) {
            JSValue sample = samples[operands[i]];
            types[i] = sample instanceof JSString ? JSString.class : sample instanceof JSNumber ? JSNumber.class : null;
            if (types[i] == null) {
                value(operands[i]).invoke(ACCEPTS_ARGUMENT).jump(JvmCode.IFEQ, failure);
            } else {
                value(operands[i]).instanceOf(types[i]).jump(JvmCode.IFEQ, other);
            }
        }
        JvmCode.Label start = code.here();
        code.push(function.callback(), JSNativeCallback.class).load(JSContext.class, context);
        value(step.left()).cast(function.type());
        if (types.length == 0) {
            code.push(JSValue.NO_ARGS, JSValue[].class);
        } else {
            code.array(JSValue.class, types.length);
            for (int i = 0; i < types.length; i++) {
                code.emit(JvmCode.DUP).push(i);
                if (step.unboxed()) {
                    box(operands[i]);
                } else {
                    value(operands[i]);
                    if (types[i] != null) {
                        code.cast(types[i]);
                    }
                }
                code.emit(JvmCode.AASTORE);
            }
        }
        code.invoke(CALL).store(JSValue.class, result);
        JvmCode.Label end = code.here();
        code.guard(start, end, thrownError, JSException.class);
        code.guard(start, end, thrownError, JSErrorException.class);
        code.guard(start, end, thrownError, StackOverflowError.class);
        code.load(JSContext.class, context).invoke(HAS_PENDING_EXCEPTION).jump(JvmCode.IFNE, scriptError);
        if (other.isUsed()) {
            code.jump(JvmCode.GOTO, called);
            code.bind(other);
            evaluate(step);
            code.bind(called);
        }
    }

    /** A range keeps the receiver in its value local, so method lookup still sees a primitive string. */
    private void callString(ValueLoop.Step step, JSNativeCallback.Pure method) {
        code.load(JSNativeCallback.Pure.class, target).push(method, method.getClass()).jump(JvmCode.IF_ACMPNE, failure);
        if (method instanceof StringPrototype.Range range) {
            if (stringRanges.holds(step.left())) {
                code.push(range, StringPrototype.Range.class).load(long.class, stringRanges.bounds[step.left()]);
            } else {
                value(step.left()).instanceOf(JSString.class).jump(JvmCode.IFEQ, failure);
                code.push(range, StringPrototype.Range.class);
                value(step.left()).cast(JSString.class).invoke(STRING_LENGTH).emit(JvmCode.I2L);
            }
            stringIndex(step.right(), step.arity() > 0, 0);
            stringIndex(step.second(), step.arity() > 1, Integer.MAX_VALUE);
            code.invoke(STRING_BOUNDS).store(long.class, stringRanges.bounds[step.output()]);
            value(step.left());
            storeValue(step.output());
        } else {
            code.push(method, StringPrototype.CharacterAt.class);
            value(step.left()).cast(JSString.class).load(long.class, stringRanges.bounds[step.left()]);
            stringIndex(step.right(), step.arity() > 0, 0);
            if (isNumeric(step) && (method == StringPrototype.CharacterAt.CODE_UNIT
                    || method == StringPrototype.CharacterAt.CODE_POINT)) {
                code.invoke(STRING_CODE);
                if (method == StringPrototype.CharacterAt.CODE_UNIT) {
                    store(double.class, step.output());
                } else {
                    keepNumber(step);
                }
            } else {
                code.invoke(STRING_CHARACTER);
                keepResult(step, false);
            }
        }
        code.load(VirtualMachine.class, virtualMachine).invoke(CHECK_INTERRUPT);
    }

    /** Check a function that is another one than in the iteration before. */
    private void check(int index, ValueLoop.Step step) {
        JvmCode.Label passed = new JvmCode.Label();
        value(step.left()).jump(JvmCode.IFNULL, failure);
        value(step.left()).load(JSValue.class, checked[index]).jump(JvmCode.IF_ACMPEQ, passed);
        Runnable check = () -> {
            code.push(step.intrinsic(), JSNativeCallback.Pure.class).load(JSContext.class, context);
            value(step.left()).push(0);
            value(step.left());
            value(step.left()).invoke(EVALUATE_VALUES).jump(JvmCode.IFNULL, failure);
            value(step.left()).store(JSValue.class, checked[index]);
        };
        if (!compact && nest == null) {
            code.load(JSValue.class, checked[index]);
            jumpOutside(JvmCode.IFNULL, check);
        }
        check.run();
        code.bind(passed);
        if (step.toValue()) {
            value(step.left());
            storeValue(step.output());
        }
    }

    /** Leave the iteration unless an array takes an element. */
    private void checkElement(ValueLoop.Step store) {
        if (store.intrinsic() != null) {
            code.push(store.intrinsic(), NumberStore.class);
            value(store.left());
            number(store.right());
            iterated().invoke(ACCEPTS_NUMBER).jump(JvmCode.IFEQ, failure);
            return;
        }
        value(store.left());
        number(store.right());
        if (store.unboxed()) {
            code.emit(JvmCode.ACONST_NULL);
        } else {
            value(store.second());
        }
        iterated().invoke(ACCEPTS_ELEMENT).jump(JvmCode.IFEQ, failure);
    }

    /**
     * Resolve the method and optionally prepare its store. A prepared store always reaches its commit, so its slot can
     * take the place of the pending flag. A cache hit skips neither the interrupt poll nor the store itself.
     */
    private void checkStore(int index, ValueLoop.Step step, JSNativeCallback.Write write) {
        JvmCode.Label ready = new JvmCode.Label();
        if (checked[index] != UNUSED) {
            value(step.left()).jump(JvmCode.IFNULL, failure);
            value(step.left()).load(JSValue.class, checked[index]).jump(JvmCode.IF_ACMPEQ, ready);
        }
        properties.find(index, values[step.left()], UNUSED, () -> {
            code.load(JSContext.class, context).push(step.field(), JSPropertyCache.class);
            code.push(write, JSNativeCallback.Write.class);
            value(step.left()).invoke(FINDS_STORE).jump(JvmCode.IFEQ, failure);
        });
        if (checked[index] != UNUSED) {
            code.push(write, JSNativeCallback.Write.class);
            value(step.left()).load(JSObject.class, source).invoke(PREPARE_STORE).store(int.class, pending[index]);
            code.load(int.class, pending[index]).jump(JvmCode.IFLT, failure);
            value(step.left()).store(JSValue.class, checked[index]);
            code.bind(ready);
        }
    }

    /** Find the terms of a sum and of the deferred sums among them. */
    private void collectTerms(ValueLoop.Step sum, boolean negative, ArrayList<Term> terms) {
        for (int i = 0; i < 2; i++) {
            int register = i == 0 ? sum.left() : sum.right();
            boolean negated = negative != (i == 1 && sum.opcode() == ValueLoop.SUB);
            ValueLoop.Step nested = deferred.get(register);
            if (nested == null) {
                terms.add(new Term(register, negated));
            } else {
                collectTerms(nested, negated, terms);
            }
        }
    }

    /** Make the stores that can wait here, in their order. */
    private void commit(int index) {
        BitSet possible = flow.possible(index);
        for (int i = possible.nextSetBit(0); i >= 0; i = possible.nextSetBit(i + 1)) {
            ValueLoop.Step store = steps[i];
            if (log != UNUSED && store.opcode() != GeneralValueLoop.LINK) {
                // The store has taken place.
                continue;
            }
            JvmCode.Label next = new JvmCode.Label();
            boolean value = store.opcode() == GeneralValueLoop.PUT_VALUE;
            if (!flow.certain(index).get(i)) {
                code.load(int.class, pending[i]).jump(value ? JvmCode.IFLT : JvmCode.IFEQ, next);
            }
            if (column != null) {
                code.load(double[].class, columnValues).load(int.class, this.index);
                number(store.right()).emit(JvmCode.DASTORE);
                code.load(int.class, dirty).push(1).load(int.class, this.index).emit(JvmCode.ISHL).emit(JvmCode.IOR)
                        .store(int.class, dirty);
            } else if (value) {
                value(store.left()).load(int.class, pending[i]);
                boxedItem(store);
                code.invoke(REPLACE);
            } else if (store.opcode() == GeneralValueLoop.PUT_ELEMENT) {
                putElement(store, flow.isAlone(i));
            } else if (store.opcode() == GeneralValueLoop.LINK) {
                value(store.left());
                value(store.right()).invoke(LINK);
            } else if (checked[i] != UNUSED) {
                code.push(general().writes[store.site()].store(), JSNativeCallback.PreparedStore.class);
                value(store.left()).load(int.class, pending[i]);
                if (store.unboxed()) {
                    number(store.right()).invoke(PUT_PREPARED_NUMBER);
                } else {
                    value(store.right()).invoke(PUT_PREPARED_VALUE);
                }
                code.jump(JvmCode.IFEQ, failure);
            } else if (flow.isAlone(i)) {
                code.push(general().writes[store.site()], JSNativeCallback.Write.class);
                value(store.left());
                if (store.unboxed()) {
                    number(store.right()).load(JSObject.class, source).invoke(TRY_PUT_NUMERIC_ITEM);
                } else {
                    value(store.right());
                    value(store.second()).load(JSObject.class, source).invoke(TRY_PUT_ITEM);
                }
                code.jump(JvmCode.IFEQ, failure);
            } else {
                code.load(JSContext.class, context);
                code.push(general().writes[store.site()], JSNativeCallback.Write.class);
                value(store.left());
                boxedItem(store);
                value(store.second()).invoke(PUT_ITEM);
            }
            if (nest != null && flow.isOptional(i)) {
                // The iteration can come to another header, or to this one again, without the store.
                code.push(value ? UNUSED : 0).store(int.class, pending[i]);
            }
            if (next.isUsed()) {
                code.bind(next);
            }
        }
        if (log != UNUSED) {
            code.load(UndoLog.class, log).invoke(LOG_COMMIT);
        }
        if (general().records) {
            code.load(ValueLoop.Batch.class, BATCH).invoke(KEEP_MATCHES);
        }
    }

    /** Read a number from a receiver as a method of it does. HotSpot finds the code of the method in the constant. */
    private void computeMethod(ValueLoop.Step step, NumberMethod method) {
        if (method == CollectionStep.ADVANCE) {
            value(step.left());
            number(step.right(), int.class).invoke(CURSOR_ADVANCE);
            store(int.class, step.output());
            return;
        }
        code.push(method.operation(), NumberMethod.Operation.class);
        value(step.left());
        if (method.arity() == 0) {
            code.push(0.0);
        } else {
            number(step.right());
        }
        code.invoke(COMPUTE_METHOD).store(double.class, number).load(double.class, number);
        jumpIfNumber(code, false, failure);
        code.load(double.class, number);
        Class<?> type = forms.typeOf(step);
        if (type != double.class) {
            code.emit(type == int.class ? JvmCode.D2I : JvmCode.D2L);
        }
        store(type, step.output());
    }

    /**
     * Compute a function of numbers that the plan calls, because its arguments can be of other types or because the
     * loop has called other functions in this place. The arguments are numbers now.
     *
     * @param other
     *            where to go if an argument is something else
     * @return false when the function has to be called
     */
    private boolean computePrimitive(ValueLoop.Step step, NumberFunction function, int[] operands, JvmCode.Label other,
            JvmCode.Label done) {
        if (function == null || !function.accepts(step.arity()) || step.intrinsic() != null) {
            return false;
        }
        NumberFunction.Form form = function.form();
        for (int i = 0; i < form.arity && !step.unboxed(); i++) {
            if (!(samples[operands[i]] instanceof JSNumber)) {
                return false;
            }
        }
        for (int i = 0; i < form.arity && !step.unboxed(); i++) {
            value(operands[i]).instanceOf(JSNumber.class).jump(JvmCode.IFEQ, other);
        }
        code.push(function.operation(), form.type);
        for (int i = 0; i < form.arity; i++) {
            if (step.unboxed()) {
                number(operands[i], form.operand);
            } else {
                value(operands[i]).cast(JSNumber.class).invoke(NUMBER_VALUE);
                convert(code, double.class, form.operand);
            }
        }
        code.invoke(memberOf(form));
        if (isNumeric(step) && form != NumberFunction.Form.TEST) {
            store(form.result, step.output());
        } else {
            code.invoke(form == NumberFunction.Form.TEST
                    ? TO_BOOLEAN
                    : form.result == int.class ? NUMBER_OF_INT : NUMBER_OF).store(JSValue.class, result);
            keepResult(step, true);
        }
        // The function is as fast as an operator, so it is soon enough to check for an interrupt after the batch.
        code.jump(JvmCode.GOTO, done);
        return true;
    }

    /** Check every intermediate sum at the addition site, even when only the final length is read. */
    private void concatenate(ValueLoop.Step step) {
        stringLength(step.left());
        if (!step.unboxed()) {
            stringLength(step.right());
        } else if (forms.typeOf(step.right()) == int.class) {
            number(step.right(), int.class).invoke(INTEGER_LENGTH);
        } else {
            number(step.right()).invoke(NUMBER_LENGTH);
        }
        // Each length is at most MAX_LENGTH + 1, so the sum fits in a signed int.
        int slot = values[step.output()];
        code.emit(JvmCode.IADD).store(int.class, slot);
        code.load(int.class, slot).push(JSString.MAX_LENGTH).jump(JvmCode.IF_ICMPGT, failure);
    }

    /** The string that a register always has, or null. */
    private JSString constantText(int register) {
        return forms.isConstant(register) && plan.literals[register] instanceof JSString text ? text : null;
    }

    private void create(ValueLoop.Step step) {
        Creation creation = general().creations[step.site()];
        if (!compact && creation instanceof ClosureCreation closure && closure.variablesToFill() <= MAX_COPIED) {
            createClosure(step, closure);
            return;
        }
        int[] sources = creation.sources();
        JvmCode.Label created = new JvmCode.Label();
        if (creation instanceof CopyCreation copy && !compact) {
            for (CopyLayout layout : copy.layouts()) {
                createCopy(copy, layout, created);
            }
        }
        Class<?> element = step.unboxed() ? double.class : JSValue.class;
        code.push(creation, Creation.class).load(JSContext.class, context);
        if (!step.unboxed()) {
            if (step.left() < 0) {
                code.emit(JvmCode.ACONST_NULL);
            } else {
                value(step.left());
            }
        }
        code.array(element, sources.length);
        for (int i = 0; i < sources.length; i++) {
            code.emit(JvmCode.DUP).push(i);
            if (step.unboxed()) {
                number(sources[i]).emit(JvmCode.DASTORE);
            } else {
                value(sources[i]).emit(JvmCode.AASTORE);
            }
        }
        code.invoke(step.unboxed() ? CREATE_NUMBERS : CREATE_VALUES).store(JSValue.class, result);
        bindUsed(created);
        code.load(JSValue.class, result);
        keepResult(step, false);
    }

    /**
     * Build the final array of bindings directly. The plan knows the source of every variable, so the generated code
     * needs neither a temporary array of values nor a loop to interpret the capture layout.
     */
    private void createClosure(ValueLoop.Step step, ClosureCreation closure) {
        int model = step.left();
        value(model).cast(JSBytecodeFunction.class);
        int count = closure.variablesToFill();
        if (count == 0) {
            code.emit(JvmCode.DUP).invoke(CAPTURES);
        } else {
            code.array(VarRef.class, count);
            for (int i = 0; i < count; i++) {
                code.emit(JvmCode.DUP).push(i);
                int source = closure.sourceIndex(i);
                // The model keeps its own slot numbers. Another closure can capture the same cell in a different slot.
                int shared = source < 0 ? i : closure.sharedIndex(source);
                value(source < 0 ? model : closure.sources()[source]);
                if (shared < 0) {
                    code.invoke(NEW_VARIABLE);
                } else {
                    code.cast(JSBytecodeFunction.class).invoke(CAPTURES).push(shared).emit(JvmCode.AALOAD);
                }
                code.emit(JvmCode.AASTORE);
            }
        }
        if (closure.receiverRegister() < 0) {
            value(model).cast(JSBytecodeFunction.class).invoke(CAPTURED_THIS);
        } else {
            value(closure.receiverRegister());
        }
        code.invoke(COPY_CLOSURE).store(JSValue.class, result);
        keepResult(step, true);
    }

    /**
     * Create the object of a literal with copies if the sources have certain shapes. All places are constants then, so
     * C2 needs no loop and no call for the values.
     */
    private void createCopy(CopyCreation creation, CopyLayout layout, JvmCode.Label created) {
        JvmCode.Label other = new JvmCode.Label();
        int[] sources = creation.sources();
        JSShape[] shapes = layout.sources();
        int[] offsets = new int[layout.shape().getPropertyCount()];
        int[] parts = layout.resolve(offsets);
        if (parts.length > MAX_COPIED || Arrays.stream(shapes).allMatch(Objects::isNull)) {
            return;
        }
        for (int i = 0; i < shapes.length; i++) {
            if (layout.isEmptySource(i)) {
                value(sources[i]).invoke(IS_EMPTY).jump(JvmCode.IFEQ, other);
            } else if (shapes[i] != null) {
                value(sources[i]).push(shapes[i], JSShape.class).push(layout.versions()[i]).invoke(HAS_SHAPE);
                code.jump(JvmCode.IFEQ, other);
            }
        }
        code.push(creation, CopyCreation.class).load(JSContext.class, context).push(layout.shape(), JSShape.class);
        code.array(JSValue.class, parts.length);
        for (int i = 0; i < parts.length; i++) {
            code.emit(JvmCode.DUP).push(i);
            value(sources[parts[i]]);
            if (offsets[i] >= 0) {
                code.push(offsets[i]).invoke(READ_SLOT);
            }
            code.emit(JvmCode.AASTORE);
        }
        code.invoke(CREATE_COPY).store(JSValue.class, result).jump(JvmCode.GOTO, created);
        code.bind(other);
    }

    /** Give every register that the steps read or write a local variable for each form they use. */
    private void declare() {
        if (integerFields != null) {
            fieldValues = code.addLocal(int[].class);
        }
        if (column != null) {
            columnValues = code.addLocal(double[].class);
            dirty = code.addLocal(int.class);
        }
        for (int i = 0; i < steps.length; i++) {
            ValueLoop.Step step = steps[i];
            if (forms.isDeferred(i)) {
                sums[step.output()] = code.addLocal(int.class);
                deferred.put(step.output(), step);
            } else if (NumberForms.writesNumber(step)) {
                declareNumber(step.output());
            }
            StepOperands.visit(plan, step, this);
            if (writesValue(step)) {
                declareValue(step.output());
                written.set(step.output());
            }
            if (step.opcode() == ValueLoop.CALL && step.intrinsic() == null) {
                callees[i] = code.addLocal(JSNativeCallback.Pure.class);
            }
            if (integerFields == null && step.opcode() == ValueLoop.CALL && step.intrinsic() instanceof FunctionCheck
                    || step.opcode() == GeneralValueLoop.PUT_ITEM && !compact && flow.isReached(i) && flow.isAlone(i)
                            && general().canPrepareStore(step.site())) {
                checked[i] = code.addLocal(JSValue.class);
            }
            if (column == null && step.opcode() >= GeneralValueLoop.PUT_ELEMENT
                    && step.opcode() <= GeneralValueLoop.LINK) {
                pending[i] = code.addLocal(int.class);
            }
        }
        for (ValueLoop.Move move : plan.moves) {
            if (move.number()) {
                declareNumber(move.source());
                declareNumber(move.target());
            }
            if (move.value()) {
                declareValue(move.source());
                declareValue(move.target());
            }
        }
        if (plan.loop != null) {
            declareNumber(plan.loop.counter());
            if (plan.counterValue) {
                declareValue(plan.loop.counter());
            }
        }
        if (specialize && nest == null) {
            strings = StringRun.select(plan, samples, written, code, values);
            if (strings != null) {
                strings.declare();
            }
        }
        if (stringRanges != null) {
            stringRanges.declare(code);
        }
        properties.declare();
        if (!deferred.isEmpty()) {
            for (int i = 0; i < terms.length; i++) {
                terms[i] = code.addLocal(int.class);
            }
        }
    }

    private void declareNumber(int register) {
        if (numbers[register] == UNUSED && !forms.isConstant(register) && !deferred.containsKey(register)) {
            numbers[register] = code.addLocal(forms.typeOf(register));
        }
    }

    private void declareValue(int register) {
        if (values[register] == UNUSED) {
            values[register] = code.addLocal(keepsLength(register) ? int.class : JSValue.class);
        }
    }

    /**
     * Read an element. The way that suits the array comes first, and the general one only follows where that fails. So
     * the profile of this method, and not the one of a method that all loops share, tells HotSpot which one matters.
     */
    private void element(int position, ValueLoop.Step step) {
        if (stringRanges != null && stringRanges.holds(step.left())) {
            index(step.right(), failure);
            value(step.left()).cast(JSString.class).load(long.class, stringRanges.bounds[step.left()]);
            code.load(int.class, index).invoke(STRING_ELEMENT);
            keepResult(step, false);
            return;
        }
        if (column != null || integerFields != null) {
            // All promoted fields use this index until the end of the iteration.
            int size = column != null ? column.size() : integerFields.size();
            index(step.right(), failure);
            code.load(int.class, index).jump(JvmCode.IFLT, failure);
            code.load(int.class, index).push(size).jump(JvmCode.IF_ICMPGE, failure);
            return;
        }
        JSValue sample = samples[step.left()];
        boolean typed = sample instanceof JSTypedArray array && !array.hasBigIntElements();
        boolean plain = isPlain(sample);
        boolean numeric = isNumeric(step);
        JvmCode.Label found = new JvmCode.Label();
        JvmCode.Label general = new JvmCode.Label();
        if (sample instanceof JSArray || plain ? !((JSObject) sample).hasUnboxedElements() : !numeric) {
            index(step.right(), general);
            value(step.left()).load(int.class, index).invoke(plain ? GET_REFERENCE_ELEMENT : GET_REFERENCE)
                    .store(JSValue.class, result);
            if (numeric) {
                code.load(JSValue.class, result).instanceOf(JSNumber.class).jump(JvmCode.IFEQ, general);
                code.load(JSValue.class, result).cast(JSNumber.class).invoke(NUMBER_VALUE).store(double.class, number);
                code.jump(JvmCode.GOTO, found);
            } else {
                code.load(JSValue.class, result).jump(JvmCode.IFNONNULL, found);
            }
        } else if (numeric) {
            index(step.right(), forms.isExact(position) ? failure : general);
            value(step.left());
            if (typed) {
                code.push(sample.getClass(), Class.class);
            }
            code.load(int.class, index).invoke(typed ? GET_NUMBER : plain ? GET_UNBOXED_ELEMENT : GET_UNBOXED)
                    .store(double.class, number);
            if (forms.isExact(position)) {
                keepInteger(step, general);
                code.jump(JvmCode.GOTO, found);
                code.bind(general);
                value(step.left()).load(int.class, index).invoke(ELEMENT_NUMBER_AT).store(double.class, number);
                keepInteger(step, inexact);
                code.bind(found);
                return;
            }
            code.load(double.class, number);
            jumpIfNumber(code, true, found);
        }
        bindUsed(general);
        boolean present = step.expected() && !numeric;
        boolean integer = !present && forms.typeOf(step.right()) == int.class;
        value(step.left());
        number(step.right(), integer ? int.class : double.class);
        if (numeric) {
            code.invoke(integer ? ELEMENT_NUMBER_AT : ELEMENT_NUMBER).store(double.class, number);
            code.load(double.class, number);
            jumpIfNumber(code, false, failure);
            bindUsed(found);
            code.load(double.class, number);
            store(double.class, step.output());
        } else {
            code.invoke(present ? OWN_ELEMENT : integer ? ELEMENT_AT : ELEMENT).store(JSValue.class, result);
            code.load(JSValue.class, result).jump(JvmCode.IFNULL, failure);
            bindUsed(found);
            keepResult(step, true);
        }
    }

    /** Start the method: give each local variable a value, and check those that have to hold integers. */
    private void enter() {
        code.load(ValueLoop.Batch.class, BATCH).get(VM).store(VirtualMachine.class, virtualMachine);
        code.load(VirtualMachine.class, virtualMachine).get(CONTEXT).store(JSContext.class, context);
        code.load(ValueLoop.Batch.class, BATCH).get(COUNT).store(int.class, count);
        code.load(ValueLoop.Batch.class, BATCH).get(NUMBERS).store(double[].class, numbersArray);
        code.load(ValueLoop.Batch.class, BATCH).get(VALUES).store(JSValue[].class, valuesArray);
        code.push(0).store(int.class, position).push(0).store(int.class, budget).push(0).store(int.class, condition);
        code.push(0).store(int.class, place).push(0).store(int.class, index).push(0).store(int.class, resolved);
        code.push(0L).store(long.class, length).push(0.0).store(double.class, number);
        code.emit(JvmCode.ACONST_NULL).store(JSValue.class, result);
        code.emit(JvmCode.ACONST_NULL).store(JSNativeCallback.Pure.class, target);
        if (plan instanceof GeneralValueLoop) {
            code.load(ValueLoop.Batch.class, BATCH).get(SOURCE).store(JSObject.class, source);
            code.load(JSContext.class, context).invoke(GET_GLOBAL).store(JSObject.class, global);
        }
        if (integerFields != null) {
            code.emit(JvmCode.ACONST_NULL).store(int[].class, fieldValues);
        }
        if (column != null) {
            code.emit(JvmCode.ACONST_NULL).store(double[].class, columnValues);
            code.push(0).store(int.class, dirty);
        }
        if (generator != null) {
            keepGenerator();
        }
        if (nest != null) {
            code.load(ValueLoop.Batch.class, BATCH).get(PASSES).store(int.class, passes);
            code.push(0).store(int.class, header);
            keepPasses();
            code.emit(JvmCode.ACONST_NULL).store(Throwable.class, thrown);
            if (log != UNUSED) {
                code.load(ValueLoop.Batch.class, BATCH).get(LOG).store(UndoLog.class, log);
            }
        }
        if (itemNumbers != UNUSED) {
            code.load(ValueLoop.Batch.class, BATCH).get(ITEM_NUMBERS).store(double[].class, itemNumbers);
        }
        if (items != UNUSED) {
            code.load(ValueLoop.Batch.class, BATCH).get(ITEMS).invoke(ITEMS_FIRST).store(JSValue[].class, items);
            code.load(ValueLoop.Batch.class, BATCH).get(ITEMS).invoke(ITEMS_SECOND).store(JSValue[].class, secondItems);
        }
        for (int i = 0; i < numbers.length; i++) {
            if (numbers[i] != UNUSED) {
                Class<?> type = forms.typeOf(i);
                if (type == double.class) {
                    code.push(0.0);
                } else if (type == long.class) {
                    code.push(0L);
                } else {
                    code.push(0);
                }
                code.store(type, numbers[i]);
            }
            if (sums[i] != UNUSED) {
                code.push(0).store(int.class, sums[i]);
            }
            if (stringRanges != null && stringRanges.holds(i)) {
                code.push(0L).store(long.class, stringRanges.bounds[i]);
            }
            if (keepsLength(i)) {
                code.push(0).store(int.class, values[i]);
            } else if (values[i] != UNUSED) {
                code.emit(JvmCode.ACONST_NULL).store(JSValue.class, values[i]);
            }
        }
        for (int i = 0; i < steps.length; i++) {
            if (callees[i] != UNUSED) {
                code.emit(JvmCode.ACONST_NULL).store(JSNativeCallback.Pure.class, callees[i]);
            }
            if (checked[i] != UNUSED) {
                code.emit(JvmCode.ACONST_NULL).store(JSValue.class, checked[i]);
            }
            if (pending[i] != UNUSED) {
                code.push(0).store(int.class, pending[i]);
            }
        }
        if (strings != null) {
            strings.enter();
        }
        properties.enter();
        for (int slot : terms) {
            if (slot != UNUSED) {
                code.push(0).store(int.class, slot);
            }
        }
        for (int i = 0; i < numbers.length; i++) {
            double limit = forms.getLimit(i);
            if (limit > 0 && numbers[i] != UNUSED) {
                code.load(double[].class, numbersArray).push(i).emit(JvmCode.DALOAD);
                if (limit == Integer.MAX_VALUE) {
                    code.invoke(IS_INT32);
                } else {
                    code.push(limit).invoke(IS_INTEGER);
                }
                code.jump(JvmCode.IFEQ, mismatch);
            }
        }
    }

    /** Run what a call has for its target, and store the result, or null. */
    private void evaluate(ValueLoop.Step step) {
        if (step.intrinsic() != null) {
            code.push(step.intrinsic(), JSNativeCallback.Pure.class);
        } else {
            code.load(JSNativeCallback.Pure.class, target);
        }
        code.load(JSContext.class, context);
        value(step.left()).push(step.arity());
        if (step.unboxed()) {
            number(step.right());
            number(step.second()).invoke(EVALUATE_NUMBERS);
        } else {
            value(step.right());
            value(step.second()).invoke(EVALUATE_VALUES);
        }
        code.store(JSValue.class, result);
    }

    /**
     * Compute a function of numbers. HotSpot finds the code of the function through the constant, inlines it and has an
     * instruction for many of the methods of {@link Math}.
     */
    private void evaluateNumbers(ValueLoop.Step step) {
        NumberFunction function = forms.functionOf(step);
        NumberFunction.Form form = function.form();
        int[] operands = Arrays.copyOf(new int[]{step.left(), step.right()}, form.arity);
        if (form.operand == int.class) {
            for (int operand : operands) {
                sum(operand);
            }
        }
        code.push(function.operation(), form.type);
        for (int operand : operands) {
            number(operand, form.operand);
        }
        code.invoke(memberOf(form));
        store(form.result == double.class ? double.class : int.class, step.output());
    }

    /** What a call has run so far, or null if the code should not depend on that. */
    private JSNativeCallback.Pure findKnown(ValueLoop.Step step) {
        if (compact || step.arity() > 2) {
            return null;
        }
        if (step.intrinsic() != null) {
            return step.intrinsic();
        }
        JSValue sample = samples[step.callee() < 0 ? step.left() : step.callee()];
        return sample == null
                ? null
                : step.callee() < 0 ? resolve(realm, step.field(), sample, step.contract()) : resolve(realm, sample);
    }

    /** Push what a call runs, or null. */
    private JvmCode findPure(ValueLoop.Step step) {
        code.load(JSContext.class, context);
        if (step.callee() < 0) {
            code.push(step.field(), JSPropertyCache.class);
            return value(step.left()).push(step.contract(), JSNativeCallback.Contract.class).invoke(RESOLVE_METHOD);
        }
        return value(step.callee()).invoke(RESOLVE_CALLEE);
    }

    /** Find what a call runs. The rules are those of {@link GeneralValueLoop#interpret}. */
    private void findTarget(int index, ValueLoop.Step step) {
        JvmCode.Label found = new JvmCode.Label();
        JvmCode.Label unstable = new JvmCode.Label();
        if (!step.stable()) {
            value(step.left()).instanceOf(JSString.class).jump(JvmCode.IFEQ, unstable);
        }
        if (compact) {
            JvmCode.Label known = new JvmCode.Label();
            code.load(JSNativeCallback.Pure.class, callees[index]).jump(JvmCode.IFNONNULL, known);
            resolve(step, callees[index]);
            code.bind(known);
        } else if (isFixed(step)) {
            JvmCode.Label known = new JvmCode.Label();
            code.load(JSNativeCallback.Pure.class, callees[index]).jump(JvmCode.IFNONNULL, known);
            if (nest == null) {
                code.load(int.class, resolved).jump(JvmCode.IFNE, failure);
                targets = targets == null ? outside(this::resolveTargets) : targets;
                code.jump(JvmCode.GOTO, targets);
            } else {
                // The start of the method has looked for it.
                code.jump(JvmCode.GOTO, failure);
            }
            code.bind(known);
        } else {
            code.load(JSNativeCallback.Pure.class, callees[index]);
            jumpOutside(JvmCode.IFNULL, () -> resolve(step, callees[index]));
        }
        code.load(JSNativeCallback.Pure.class, callees[index]).store(JSNativeCallback.Pure.class, target);
        if (!step.stable()) {
            code.jump(JvmCode.GOTO, found);
            code.bind(unstable);
            properties.find(index, values[step.left()], target, () -> resolve(step, target));
            code.bind(found);
        }
    }

    private GeneralValueLoop general() {
        return (GeneralValueLoop) plan;
    }

    /** Generate the class. Return null if HotSpot would not compile the method. */
    private CompiledLoop generate() throws IllegalAccessException {
        code.addLocal(CompiledLoop.class);
        code.addLocal(ValueLoop.Batch.class);
        virtualMachine = code.addLocal(VirtualMachine.class);
        context = code.addLocal(JSContext.class);
        count = code.addLocal(int.class);
        numbersArray = code.addLocal(double[].class);
        valuesArray = code.addLocal(JSValue[].class);
        position = code.addLocal(int.class);
        budget = code.addLocal(int.class);
        condition = code.addLocal(int.class);
        place = code.addLocal(int.class);
        resolved = code.addLocal(int.class);
        index = code.addLocal(int.class);
        length = code.addLocal(long.class);
        number = code.addLocal(double.class);
        result = code.addLocal(JSValue.class);
        target = code.addLocal(JSNativeCallback.Pure.class);
        boolean general = plan instanceof GeneralValueLoop;
        source = general ? code.addLocal(JSObject.class) : UNUSED;
        global = general ? code.addLocal(JSObject.class) : UNUSED;
        if (generator != null) {
            generatorFirst = code.addLocal(long.class);
            generatorSecond = code.addLocal(long.class);
        }
        if (nest != null) {
            passes = code.addLocal(int.class);
            header = code.addLocal(int.class);
            kept = Arrays.stream(nest.loops).allMatch(loop -> loop.commits) ? UNUSED : code.addLocal(int.class);
            thrown = code.addLocal(Throwable.class);
            log = nest.logs ? code.addLocal(UndoLog.class) : UNUSED;
        }
        boolean iterates = general && general().iterates;
        boolean iteratesNumbers = iterates && general().iteratesNumbers;
        itemNumbers = iteratesNumbers ? code.addLocal(double[].class) : UNUSED;
        items = iterates && !iteratesNumbers ? code.addLocal(JSValue[].class) : UNUSED;
        secondItems = iterates && !iteratesNumbers ? code.addLocal(JSValue[].class) : UNUSED;
        declare();
        enter();
        JvmCode.Label restart = new JvmCode.Label();
        code.bind(restart);
        load();
        if (strings != null) {
            strings.load(mismatch);
        }
        if (integerFields != null) {
            code.push(integerFields, IntegerFields.class).load(JSValue.class, values[integerFields.array()])
                    .load(JSContext.class, context).invoke(LOAD_FIELDS).store(int[].class, fieldValues);
            code.load(int[].class, fieldValues).jump(JvmCode.IFNULL, mismatch);
        }
        if (column != null) {
            code.push(column, FieldColumn.class).load(JSValue.class, values[column.array()])
                    .load(JSObject.class, global).invoke(LOAD_COLUMN).store(double[].class, columnValues);
            code.load(double[].class, columnValues).jump(JvmCode.IFNULL, mismatch);
        }
        if (nest != null) {
            resolveTargets();
        }
        generateLoop(restart);
        if (code.size() > MAX_CODE_SIZE) {
            return null;
        }
        type.addMethod(0, RUN.name(), RUN.descriptor(), code);
        return type.define(MethodHandles.lookup(), CompiledLoop.class);
    }

    /**
     * @param restart
     *            where the registers are loaded, to start the current iteration again
     */
    private void generateLoop(JvmCode.Label restart) {
        JvmCode.Label start = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        code.bind(start);
        if (nest != null) {
            code.push(0).store(int.class, header);
        }
        // C2 optimizes a loop whose limit does not change in special ways. That is good for arithmetic and bad
        // for a body with calls. Reading the limit again tells the two apart, because a call could have changed
        // it.
        code.load(int.class, count).load(ValueLoop.Batch.class, BATCH).get(LIMIT).jump(JvmCode.IF_ICMPGE, end);
        NumericLoopDecoder.Header loop = plan.loop;
        if (nest != null) {
            code.load(int.class, passes).load(ValueLoop.Batch.class, BATCH).get(RESERVE).jump(JvmCode.IF_ICMPLE, end);
            code.increment(passes, -1);
            keepPasses();
        }
        keepBudget();
        for (int i = 0; i < steps.length; i++) {
            if (pending[i] != UNUSED && flow.isOptional(i)) {
                code.push(steps[i].opcode() == GeneralValueLoop.PUT_VALUE ? UNUSED : 0).store(int.class, pending[i]);
            }
        }
        for (int i = 0; i < steps.length; i++) {
            if (flow.labels[i] != null) {
                code.bind(flow.labels[i]);
                // Another path may not have made the check.
                iterable.clear();
            }
            if (flow.isReached(i)) {
                step(i);
            }
        }
        if (flow.labels[steps.length] != null) {
            code.bind(flow.labels[steps.length]);
        }
        for (ValueLoop.Move move : plan.moves) {
            if (move.number()) {
                move(move.source(), move.target());
            }
            if (move.value()) {
                value(move.source()).store(JSValue.class, values[move.target()]);
            }
        }
        if (loop != null) {
            code.increment(numbers[loop.counter()], loop.increment());
            if (plan.counterValue) {
                // C2 generates faster code for bodies that create objects than if the next iteration began with this.
                box(loop.counter()).store(JSValue.class, values[loop.counter()]);
            }
        }
        code.increment(count, 1);
        if (generator != null) {
            keepGenerator();
        }
        code.jump(JvmCode.GOTO, start);
        if (inexact.isUsed()) {
            code.bind(inexact);
            // A hole says nothing about the numbers of an array.
            code.load(double.class, number);
            jumpIfNumber(code, false, failure);
            code.load(ValueLoop.Batch.class, BATCH).push(1).put(INEXACT).jump(JvmCode.GOTO, failure);
        }
        if (scriptError.isUsed()) {
            // The interpreter calls the function again and has the error then.
            code.bindHandler(thrownError);
            code.emit(JvmCode.POP).bind(scriptError);
            code.load(JSContext.class, context).invoke(CLEAR_PENDING_EXCEPTION).jump(JvmCode.GOTO, failure);
        }
        if (failure.isUsed()) {
            code.bind(failure);
            if (polls) {
                code.load(VirtualMachine.class, virtualMachine).load(int.class, budget).put(INTERRUPT_COUNTER);
            }
            if (nest != null) {
                code.load(ValueLoop.Batch.class, BATCH).push(1).put(FAILED);
            }
        }
        code.bind(end);
        bindUsed(exhausted);
        leave();
        code.push(1).emit(JvmCode.IRETURN);
        JvmCode.Label outsideStart = code.here();
        generateOutside(restart);
        JvmCode.Label outsideEnd = code.here();
        code.bind(mismatch);
        while (code.size() <= MAX_INLINED_SIZE) {
            code.emit(JvmCode.NOP);
        }
        code.push(0).emit(JvmCode.IRETURN);
        // The completed iterations count, whatever has stopped the next one.
        JvmCode.Label handler = new JvmCode.Label();
        code.guard(start, end, handler, Throwable.class);
        if (nest != null && !outside.isEmpty()) {
            code.guard(outsideStart, outsideEnd, handler, Throwable.class);
        }
        code.bindHandler(handler);
        if (nest != null) {
            // The jumps to what each header needs take place with an empty operand stack.
            code.store(Throwable.class, thrown);
        }
        leave();
        if (nest != null) {
            code.load(Throwable.class, thrown);
        }
        code.emit(JvmCode.ATHROW);
    }

    /**
     * Generate what a batch does only once in some place. It is outside of the loop, because HotSpot would keep
     * registers free for it in every iteration. The iteration starts again afterwards. It has changed nothing so far.
     */
    private void generateOutside(JvmCode.Label restart) {
        if (outside.isEmpty()) {
            return;
        }
        if (nest != null) {
            for (int i = 0; i < outside.size(); i++) {
                code.bind(outsideLabels.get(i));
                outside.get(i).run();
                code.jump(JvmCode.GOTO, returns.get(i));
            }
            return;
        }
        JvmCode.Label[] bodies = new JvmCode.Label[outside.size()];
        JvmCode.Label prepare = new JvmCode.Label();
        for (int i = 0; i < bodies.length; i++) {
            bodies[i] = new JvmCode.Label();
            code.bind(outsideLabels.get(i));
            code.push(i).store(int.class, place).jump(JvmCode.GOTO, prepare);
        }
        code.bind(prepare);
        code.load(VirtualMachine.class, virtualMachine).load(int.class, budget).put(INTERRUPT_COUNTER);
        // The search can use up the stack. The completed iterations count nevertheless.
        leave();
        code.load(int.class, place).tableSwitch(bodies, bodies[bodies.length - 1]);
        for (int i = 0; i < bodies.length; i++) {
            code.bind(bodies[i]);
            outside.get(i).run();
            code.jump(JvmCode.GOTO, restart);
        }
    }

    /** Store the number of a register as the index of an element. Jump if it is not an integer. */
    private void index(int register, JvmCode.Label other) {
        if (forms.typeOf(register) != double.class) {
            // A longer integer with other high bits is not equal to its low ones.
            Class<?> type = forms.typeOf(register);
            number(register, int.class).store(int.class, index);
            if (type == long.class) {
                code.load(int.class, index).emit(JvmCode.I2L);
                number(register, long.class).emit(JvmCode.LCMP).jump(JvmCode.IFNE, other);
            }
            return;
        }
        number(register).emit(JvmCode.D2I).store(int.class, index);
        code.load(int.class, index).emit(JvmCode.I2D);
        number(register).emit(JvmCode.DCMPL).jump(JvmCode.IFNE, other);
    }

    /** Whether a call has the same target for a whole batch, which is known before the first iteration. */
    private boolean isFixed(ValueLoop.Step step) {
        return step.stable() && !written.get(step.callee() < 0 ? step.left() : step.callee());
    }

    /**
     * Read an element for an array pattern. An iteration checks the array for the first one, and nothing changes it.
     */
    private void item(ValueLoop.Step step) {
        if (!iterable.get(step.left())) {
            code.load(JSContext.class, context);
            value(step.left()).invoke(HAS_INTRINSIC_ITERATION).jump(JvmCode.IFEQ, failure);
            iterable.set(step.left());
        }
        value(step.left());
        number(step.right(), int.class).invoke(isNumeric(step) ? ITEM_NUMBER : ITEM);
        if (isNumeric(step)) {
            keepNumber(step);
        } else {
            keepResult(step, false);
        }
    }

    /** Push the collection that the loop iterates, or null. */
    private JvmCode iterated() {
        return general().iterates ? code.load(JSObject.class, source) : code.emit(JvmCode.ACONST_NULL);
    }

    /**
     * Jump to code that a batch runs only once in this place. A nest goes on after the jump, because it cannot start
     * again in the middle.
     */
    private void jumpOutside(int condition, Runnable body) {
        code.jump(condition, outside(body));
        if (nest != null) {
            JvmCode.Label next = new JvmCode.Label();
            code.bind(next);
            returns.add(next);
        }
    }

    /** Note what the interrupt counter is before an iteration. */
    private void keepBudget() {
        if (polls) {
            code.load(VirtualMachine.class, virtualMachine).get(INTERRUPT_COUNTER).store(int.class, budget);
        }
    }

    /**
     * Note the state of the generator of random numbers after an iteration. It goes back there when the next one does
     * not complete, because the interpreter draws the numbers of that iteration again.
     */
    private void keepGenerator() {
        code.push(generator, RandomNumbers.class).invoke(GET_FIRST).store(long.class, generatorFirst);
        code.push(generator, RandomNumbers.class).invoke(GET_SECOND).store(long.class, generatorSecond);
    }

    /**
     * Store the number that a step has read from an array as a 32-bit integer.
     *
     * @param other
     *            where to go if it is another number, or not one
     */
    private void keepInteger(ValueLoop.Step step, JvmCode.Label other) {
        code.load(double.class, number).emit(JvmCode.D2I).store(int.class, numbers[step.output()]);
        code.load(int.class, numbers[step.output()]).emit(JvmCode.I2D).load(double.class, number).emit(JvmCode.DCMPL);
        code.jump(JvmCode.IFNE, other);
    }

    /** Check the number on the operand stack that a step has read from an array, and store it. */
    private void keepNumber(ValueLoop.Step step) {
        code.store(double.class, number).load(double.class, number);
        jumpIfNumber(code, false, failure);
        code.load(double.class, number);
        store(double.class, step.output());
    }

    /** Note the passes that are left at a header where the interpreter can take over. */
    private void keepPasses() {
        if (kept != UNUSED) {
            code.load(int.class, passes).store(int.class, kept);
        }
    }

    /** Check what a step gives, and store it in the forms that other steps read. */
    private void keepResult(ValueLoop.Step step, boolean present) {
        if (!present) {
            code.store(JSValue.class, result);
        }
        if (step.toNumber()) {
            code.load(JSValue.class, result).instanceOf(JSNumber.class).jump(JvmCode.IFEQ, failure);
            code.load(JSValue.class, result).cast(JSNumber.class).invoke(NUMBER_VALUE);
            store(double.class, step.output());
        } else if (!present) {
            code.load(JSValue.class, result).jump(JvmCode.IFNULL, failure);
        }
        if (step.toValue()) {
            code.load(JSValue.class, result);
            storeValue(step.output());
        }
    }

    private boolean keepsLength(int register) {
        return stringLengths != null && stringLengths.get(register);
    }

    /** Write back what a later iteration reads, and how far the batch has come. */
    private void leave() {
        if (column != null) {
            code.push(column, FieldColumn.class);
            value(column.array()).load(double[].class, columnValues).load(int.class, dirty).invoke(FLUSH_COLUMN);
        }
        if (nest != null) {
            leaveNest();
        } else {
            for (ValueLoop.Output output : plan.outputs) {
                leave(output.register);
            }
        }
        if (plan.loop != null) {
            leave(plan.loop.counter());
        }
        code.load(ValueLoop.Batch.class, BATCH).load(int.class, count).put(COUNT);
        code.load(ValueLoop.Batch.class, BATCH).load(int.class, position).put(POSITION);
        if (generator != null) {
            code.push(generator, RandomNumbers.class).load(long.class, generatorFirst).load(long.class, generatorSecond)
                    .invoke(RESTORE);
        }
    }

    private void leave(int register) {
        if (numbers[register] != UNUSED) {
            code.load(double[].class, numbersArray).push(register);
            number(register).emit(JvmCode.DASTORE);
        }
        if (values[register] != UNUSED) {
            code.load(JSValue[].class, valuesArray).push(register).load(JSValue.class, values[register]);
            if (strings != null) {
                strings.leave(register);
            }
            code.emit(JvmCode.AASTORE);
        }
    }

    /** Write back what the interpreter needs at the last header. */
    private void leaveNest() {
        JvmCode.Label[] places = new JvmCode.Label[nest.loops.length + 1];
        JvmCode.Label end = new JvmCode.Label();
        Arrays.setAll(places, i -> new JvmCode.Label());
        code.load(int.class, header).tableSwitch(places, places[0]);
        for (int i = 0; i < places.length; i++) {
            code.bind(places[i]);
            BitSet registers = new BitSet();
            for (ValueLoop.Output output : i == 0 ? plan.outputs : nest.loops[i - 1].outputs) {
                registers.set(output.register);
            }
            if (i > 0) {
                Arrays.stream(nest.loops[i - 1].getStackRegisters()).forEach(registers::set);
            }
            registers.stream().forEach(this::leave);
            code.jump(JvmCode.GOTO, end);
        }
        code.bind(end);
        code.load(ValueLoop.Batch.class, BATCH).load(int.class, passes).put(PASSES);
        code.load(ValueLoop.Batch.class, BATCH).load(int.class, header).put(PLACE);
        if (kept != UNUSED) {
            code.load(ValueLoop.Batch.class, BATCH).load(int.class, kept).load(int.class, passes).emit(JvmCode.ISUB)
                    .put(REPEATS);
        }
    }

    /** Load the registers into local variables. */
    private void load() {
        for (int i = 0; i < numbers.length; i++) {
            if (numbers[i] != UNUSED) {
                code.load(double[].class, numbersArray).push(i).emit(JvmCode.DALOAD);
                Class<?> type = forms.typeOf(i);
                if (type != double.class) {
                    code.emit(type == int.class ? JvmCode.D2I : JvmCode.D2L);
                }
                code.store(type, numbers[i]);
            }
            if (values[i] != UNUSED && !keepsLength(i)) {
                code.load(JSValue[].class, valuesArray).push(i).emit(JvmCode.AALOAD).store(JSValue.class, values[i]);
            }
        }
    }

    /** Note the step, which matters if it ends the batch. */
    private void mark(int index) {
        code.push(index).store(int.class, position);
    }

    private void move(int source, int target) {
        Class<?> type = forms.typeOf(target);
        number(source, type).store(type, numbers[target]);
    }

    /** Push the number of a register as a double. */
    private JvmCode number(int register) {
        return number(register, double.class);
    }

    /** Push the number of a register in a form that can hold it, or as the 32-bit integer that it converts to. */
    private JvmCode number(int register, Class<?> type) {
        if (forms.isConstant(register)) {
            double number = plan.numbers[register];
            return type == double.class
                    ? code.push(number)
                    : type == long.class ? code.push((long) number) : code.push(Interpreter.int32(number));
        }
        if (sums[register] != UNUSED) {
            return code.load(int.class, sums[register]);
        }
        Class<?> form = forms.typeOf(register);
        return convert(code.load(form, numbers[register]), form, type);
    }

    /** Register code that a batch runs only once in this place. Return where to jump to run it. */
    private JvmCode.Label outside(Runnable body) {
        JvmCode.Label label = new JvmCode.Label();
        outside.add(body);
        outsideLabels.add(label);
        return label;
    }

    /**
     * Store an element, first in the way that suits the array that the plan has seen.
     *
     * @param alone
     *            whether the iteration has not checked that the array takes the element. It can still end here.
     */
    private void putElement(ValueLoop.Step store, boolean alone) {
        if (store.intrinsic() != null) {
            if (alone) {
                checkElement(store);
            }
            code.push(store.intrinsic(), NumberStore.class);
            value(store.left());
            number(store.right());
            number(store.second()).invoke(STORE_NUMBER);
            return;
        }
        JvmCode.Label stored = new JvmCode.Label();
        JvmCode.Label general = new JvmCode.Label();
        if (isPlain(samples[store.left()])) {
            index(store.right(), general);
            value(store.left()).load(int.class, index);
            if (store.unboxed()) {
                number(store.second()).invoke(REPLACE_NUMBER);
            } else {
                value(store.second()).invoke(REPLACE_REFERENCE);
            }
            code.jump(JvmCode.IFNE, stored);
        } else if (store.unboxed()) {
            if (!(samples[store.left()] instanceof JSTypedArray array)) {
                index(store.right(), general);
                value(store.left()).load(int.class, index);
                number(store.second());
                iterated().invoke(TRY_PUT_NUMBER).jump(JvmCode.IFNE, stored);
            } else if (!array.hasBigIntElements() && !general().iterates) {
                index(store.right(), general);
                value(store.left()).push(array.getClass(), Class.class).load(int.class, index);
                number(store.second()).invoke(TRY_PUT_TYPED).jump(JvmCode.IFNE, stored);
            }
        } else if (samples[store.left()] instanceof JSArray array) {
            index(store.right(), general);
            if (array.hasUnboxedElements()) {
                value(store.second()).instanceOf(JSNumber.class).jump(JvmCode.IFEQ, general);
                value(store.left()).load(int.class, index);
                value(store.second()).cast(JSNumber.class).invoke(NUMBER_VALUE);
                iterated().invoke(TRY_PUT_NUMBER).jump(JvmCode.IFNE, stored);
            } else {
                value(store.left()).load(int.class, index);
                value(store.second());
                iterated().invoke(TRY_PUT_REFERENCE).jump(JvmCode.IFNE, stored);
            }
        }
        bindUsed(general);
        if (alone) {
            checkElement(store);
        }
        value(store.left());
        number(store.right());
        if (store.unboxed()) {
            number(store.second()).invoke(PUT_NUMBER);
        } else {
            value(store.second()).invoke(PUT_ELEMENT);
        }
        bindUsed(stored);
    }

    @Override
    public void readNumber(int register) {
        declareNumber(register);
    }

    @Override
    public void readValue(int register) {
        declareValue(register);
    }

    private void resolve(ValueLoop.Step step, int slot) {
        findPure(step).store(JSNativeCallback.Pure.class, slot).load(JSNativeCallback.Pure.class, slot);
        code.jump(JvmCode.IFNULL, failure);
        if (step.expected()) {
            // A store into a collection that this iteration has not made yet can matter.
            code.load(JSNativeCallback.Pure.class, slot).instanceOf(JSNativeCallback.Read.class);
            code.jump(JvmCode.IFNE, failure);
        }
    }

    /** Resolve the targets of all calls that are the same for the whole batch. One that is missing stays null. */
    private void resolveTargets() {
        for (int i = 0; i < steps.length; i++) {
            ValueLoop.Step step = steps[i];
            if (callees[i] == UNUSED || !isFixed(step)) {
                continue;
            }
            JvmCode.Label next = new JvmCode.Label();
            value(step.callee() < 0 ? step.left() : step.callee()).jump(JvmCode.IFNULL, next);
            findPure(step).store(JSNativeCallback.Pure.class, callees[i]);
            if (step.expected()) {
                code.load(JSNativeCallback.Pure.class, callees[i]).instanceOf(JSNativeCallback.Read.class);
                code.jump(JvmCode.IFEQ, next);
                code.emit(JvmCode.ACONST_NULL).store(JSNativeCallback.Pure.class, callees[i]);
            }
            code.bind(next);
        }
        code.push(1).store(int.class, resolved);
    }

    /** Begin an iteration of a loop inside. */
    private void startInnerLoop(int index, ValueLoop.Step step) {
        LoopNest.Loop loop = nest.loops[step.site()];
        if (loop.commits) {
            code.push(step.site() + 1).store(int.class, header);
            if (generator != null) {
                keepGenerator();
            }
            code.increment(passes, -1).load(int.class, passes).jump(JvmCode.IFLT, exhausted);
            keepPasses();
            keepBudget();
        } else {
            // The interpreter has to repeat what has led here if no pass is left.
            JvmCode.Label next = new JvmCode.Label();
            code.increment(passes, -1).load(int.class, passes).jump(JvmCode.IFGE, next);
            mark(index);
            code.jump(JvmCode.GOTO, failure);
            code.bind(next);
        }
    }

    private void step(int index) {
        ValueLoop.Step step = steps[index];
        int opcode = step.opcode();
        switch (opcode) {
            case ValueLoop.ADD, ValueLoop.MUL, ValueLoop.SUB -> {
                if (!forms.isDeferred(index)) {
                    calculate(step);
                }
            }
            case ValueLoop.DIV -> {
                number(step.left());
                number(step.right()).emit(JvmCode.DDIV);
                store(double.class, step.output());
            }
            case ValueLoop.MOD -> {
                number(step.left());
                number(step.right()).invoke(REMAINDER);
                store(double.class, step.output());
            }
            case ValueLoop.AND, ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.XOR -> {
                sum(step.left());
                sum(step.right());
                number(step.left(), int.class);
                number(step.right(), int.class).emit(switch (opcode) {
                    case ValueLoop.AND -> JvmCode.IAND;
                    case ValueLoop.OR -> JvmCode.IOR;
                    case ValueLoop.SAR -> JvmCode.ISHR;
                    case ValueLoop.SHL -> JvmCode.ISHL;
                    default -> JvmCode.IXOR;
                });
                store(int.class, step.output());
            }
            case ValueLoop.SHR -> {
                sum(step.left());
                sum(step.right());
                number(step.left(), int.class);
                number(step.right(), int.class).emit(JvmCode.IUSHR);
                Class<?> type = forms.typeOf(step);
                if (type != int.class) {
                    code.emit(JvmCode.I2L).push(0xFFFF_FFFFL).emit(JvmCode.LAND);
                }
                store(type, step.output());
            }
            case ValueLoop.EVALUATE -> evaluateNumbers(step);
            case ValueLoop.INT32 -> {
                sum(step.left());
                number(step.left(), int.class);
                store(int.class, step.output());
            }
            case ValueLoop.BOX -> {
                box(step.left());
                storeValue(step.output());
            }
            case BranchingValueLoop.UNBOX -> {
                value(step.left()).instanceOf(JSNumber.class).jump(JvmCode.IFEQ, failure);
                value(step.left()).cast(JSNumber.class).invoke(NUMBER_VALUE);
                store(double.class, step.output());
            }
            case BranchingValueLoop.MOVE -> move(step.left(), step.output());
            case BranchingValueLoop.COPY -> {
                if (strings != null) {
                    strings.copy(step.left(), step.output());
                }
                value(step.left());
                storeValue(step.output());
            }
            case BranchingValueLoop.JUMP -> code.jump(JvmCode.GOTO, flow.target(index));
            case BranchingValueLoop.EQUAL, BranchingValueLoop.LESS, BranchingValueLoop.LESS_EQUAL,
                    BranchingValueLoop.NONZERO, BranchingValueLoop.NULLISH, BranchingValueLoop.SAME,
                    BranchingValueLoop.TRUTHY, BranchingValueLoop.UNDETECTABLE ->
                branch(opcode, step.left(), step.right(), step.expected(), flow.target(index));
            case BranchingValueLoop.TEST -> test(step);
            case BranchingValueLoop.REQUIRE -> value(step.left()).jump(JvmCode.IFNULL, failure);
            case BranchingValueLoop.EXIT -> {
                mark(index);
                code.jump(JvmCode.GOTO, failure);
            }
            case ValueLoop.CALL -> {
                // In a loop over integer fields the only calls are guards that ran on entry.
                if (integerFields == null) {
                    call(index, step);
                }
            }
            case ValueLoop.FIELD -> {
                if (integerFields != null) {
                    if (step.toNumber()) {
                        code.load(int[].class, fieldValues).load(int.class, this.index);
                        int offset = integerFields.offset(step);
                        if (offset != 0) {
                            code.push(offset).emit(JvmCode.IADD);
                        }
                        code.emit(JvmCode.IALOAD);
                        store(int.class, step.output());
                    }
                    return;
                }
                if (column != null) {
                    code.load(double[].class, columnValues).load(int.class, this.index).emit(JvmCode.DALOAD);
                    store(double.class, step.output());
                    return;
                }
                properties.find(index, values[step.left()], result, () -> {
                    code.push(step.field(), JSPropertyCache.class).load(JSContext.class, context);
                    value(step.left()).invoke(GET_FIELD).store(JSValue.class, result);
                    code.load(JSValue.class, result).jump(JvmCode.IFNULL, failure);
                });
                keepResult(step, true);
            }
            case ValueLoop.LENGTH -> {
                if (keepsLength(step.left())) {
                    code.load(int.class, values[step.left()]);
                    store(int.class, step.output());
                } else if (stringRanges != null && stringRanges.holds(step.left())) {
                    code.load(long.class, stringRanges.bounds[step.left()]).emit(JvmCode.L2I);
                    store(int.class, step.output());
                } else if (strings != null && strings.holds(step.left())) {
                    strings.length(step.left(), failure);
                    store(int.class, step.output());
                } else if (isNumeric(step)) {
                    value(step.left()).invoke(LENGTH_OF).store(long.class, length);
                    code.load(long.class, length).push(0L).emit(JvmCode.LCMP).jump(JvmCode.IFLT, failure);
                    code.load(long.class, length);
                    store(long.class, step.output());
                } else {
                    value(step.left()).invoke(LENGTH);
                    keepResult(step, false);
                }
            }
            case ValueLoop.ELEMENT -> element(index, step);
            case ValueLoop.COMPUTED -> {
                value(step.left());
                value(step.right()).invoke(COMPUTED);
                keepResult(step, false);
            }
            case BranchingValueLoop.TYPEOF -> {
                value(step.left()).invoke(TYPE_OF).invoke(TYPE_OF_STRING);
                keepResult(step, false);
            }
            case GeneralValueLoop.NEXT, GeneralValueLoop.NEXT_SECOND -> {
                if (itemNumbers != UNUSED) {
                    code.load(double[].class, itemNumbers).load(int.class, count).emit(JvmCode.DALOAD);
                    if (forms.isExact(index)) {
                        code.store(double.class, number);
                        keepInteger(step, inexact);
                    } else {
                        keepNumber(step);
                    }
                    return;
                }
                code.load(JSValue[].class, opcode == GeneralValueLoop.NEXT ? items : secondItems).load(int.class, count)
                        .emit(JvmCode.AALOAD);
                keepResult(step, false);
            }
            case GeneralValueLoop.APPEND -> {
                boolean hidden = step.intrinsic() == ArrayOperation.PUBLISH_RESULT;
                value(step.left());
                if (step.unboxed()) {
                    number(step.right()).invoke(hidden ? COLLECT_NUMBER : APPEND_NUMBER);
                } else {
                    value(step.right()).invoke(hidden ? COLLECT_VALUE : APPEND_VALUE);
                }
                code.jump(JvmCode.IFEQ, failure);
            }
            case GeneralValueLoop.CREATE -> create(step);
            case GeneralValueLoop.DISTINCT -> {
                value(step.left());
                value(step.right()).invoke(step.expected() ? OVERLAPS : SHARES_ELEMENTS).jump(JvmCode.IFNE, failure);
            }
            case GeneralValueLoop.PUT_COMPUTED -> {
                code.load(UndoLog.class, log);
                value(step.left());
                value(step.right());
                value(step.second()).load(JSObject.class, global).invoke(LOG_NAMED).jump(JvmCode.IFEQ, failure);
            }
            case GeneralValueLoop.PUT_ELEMENT -> {
                if (log != UNUSED) {
                    code.load(UndoLog.class, log);
                    if (step.intrinsic() != null) {
                        code.push(step.intrinsic(), NumberStore.class);
                    }
                    value(step.left());
                    number(step.right());
                    if (step.unboxed()) {
                        number(step.second());
                    } else {
                        value(step.second());
                    }
                    code.load(JSObject.class, source)
                            .invoke(step.intrinsic() != null ? LOG_STORE : step.unboxed() ? LOG_NUMBER : LOG_ELEMENT);
                    code.jump(JvmCode.IFEQ, failure);
                    return;
                }
                if (!flow.isAlone(index)) {
                    checkElement(step);
                }
                code.push(1).store(int.class, pending[index]);
            }
            case GeneralValueLoop.LINK -> code.push(1).store(int.class, pending[index]);
            case GeneralValueLoop.PUT_ITEM -> {
                mark(index);
                JSNativeCallback.Write write = general().writes[step.site()];
                checkStore(index, step, write);
                if (log != UNUSED) {
                    code.load(VirtualMachine.class, virtualMachine).invoke(CHECK_INTERRUPT);
                    code.load(UndoLog.class, log).push(write, JSNativeCallback.Write.class);
                    value(step.left());
                    boxedItem(step);
                    value(step.second()).load(JSObject.class, source).invoke(LOG_ITEM).jump(JvmCode.IFEQ, failure);
                    return;
                }
                if (!flow.isAlone(index)) {
                    code.push(write, JSNativeCallback.Write.class);
                    value(step.left());
                    if (step.unboxed()) {
                        code.emit(JvmCode.ACONST_NULL);
                    } else {
                        value(step.right());
                    }
                    code.load(JSObject.class, source).invoke(ACCEPTS_ITEM);
                    code.jump(JvmCode.IFEQ, failure);
                }
                code.load(VirtualMachine.class, virtualMachine).invoke(CHECK_INTERRUPT);
                if (checked[index] == UNUSED) {
                    code.push(1).store(int.class, pending[index]);
                }
            }
            case GeneralValueLoop.PUT_VALUE -> {
                if (column != null) {
                    // The slot passed its check at entry. The commit changes the column.
                    return;
                }
                JvmCode.Label found = new JvmCode.Label();
                if (step.intrinsic() instanceof PrivateField field) {
                    properties.findSlot(index, values[step.left()], global, pending[index], found);
                    // A read of the field can have the same constant.
                    code.push(field, JSNativeCallback.Pure.class).cast(PrivateField.class);
                    value(step.left()).invoke(FIND_PRIVATE_SLOT).store(int.class, pending[index]);
                } else {
                    properties.findSlot(index, values[step.left()], global, pending[index], found);
                    code.push(step.field(), JSPropertyCache.class);
                    value(step.left()).load(JSObject.class, global).invoke(FIND_SLOT).store(int.class, pending[index]);
                }
                code.load(int.class, pending[index]).jump(JvmCode.IFLT, failure);
                bindUsed(found);
                if (log != UNUSED) {
                    code.load(UndoLog.class, log);
                    value(step.left()).load(int.class, pending[index]);
                    if (step.unboxed()) {
                        box(step.right());
                    } else {
                        value(step.right());
                    }
                    code.invoke(LOG_VALUE);
                }
            }
            case GeneralValueLoop.COMMIT -> commit(index);
            case LoopNest.HEADER -> startInnerLoop(index, step);
            default -> throw new AssertionError(opcode);
        }
    }

    /** Store the number on the operand stack, which has a form that the register covers. */
    private void store(Class<?> form, int register) {
        Class<?> type = forms.typeOf(register);
        convert(code, form, type).store(type, numbers[register]);
    }

    private void storeValue(int register) {
        code.store(JSValue.class, values[register]);
        iterable.clear(register);
    }

    /** Truncate towards zero and saturate, since even the longest string fits in an int. Never wrap as ToInt32 does. */
    private void stringIndex(int register, boolean present, int fallback) {
        if (!present) {
            code.push((long) fallback);
        } else if (forms.typeOf(register) == double.class) {
            number(register).emit(JvmCode.D2L);
        } else {
            number(register, long.class);
        }
    }

    private void stringLength(int register) {
        if (keepsLength(register)) {
            code.load(int.class, values[register]);
        } else if (plan.literals[register] instanceof JSString text) {
            code.push(StringRun.size(text));
        } else {
            value(register).invoke(VALUE_LENGTH);
        }
    }

    /**
     * Compute a deferred sum as a 32-bit integer. The terms that the plan knows as doubles usually are integers. Adding
     * them as such spares the iteration the wait for a conversion of the sum. If one is not, add doubles.
     */
    private void sum(int register) {
        ValueLoop.Step sum = deferred.get(register);
        if (sum == null) {
            return;
        }
        ArrayList<Term> operands = new ArrayList<>();
        collectTerms(sum, false, operands);
        JvmCode.Label inexact = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        for (int i = 0; i < operands.size(); i++) {
            int operand = operands.get(i).register;
            if (forms.typeOf(operand) == double.class) {
                number(operand).emit(JvmCode.D2I).store(int.class, terms[i]);
                code.load(int.class, terms[i]).emit(JvmCode.I2D);
                number(operand).emit(JvmCode.DCMPL).jump(JvmCode.IFNE, inexact);
            }
        }
        for (int i = 0; i < operands.size(); i++) {
            Term term = operands.get(i);
            if (forms.typeOf(term.register) == double.class) {
                code.load(int.class, terms[i]);
            } else {
                number(term.register, int.class);
            }
            if (i > 0) {
                code.emit(term.negative ? JvmCode.ISUB : JvmCode.IADD);
            } else if (term.negative) {
                code.emit(JvmCode.INEG);
            }
        }
        code.store(int.class, sums[register]);
        if (inexact.isUsed()) {
            code.jump(JvmCode.GOTO, end);
            code.bind(inexact);
            sumDoubles(sum);
            code.invoke(INT32).store(int.class, sums[register]);
            code.bind(end);
        }
    }

    private void sumDoubles(int register) {
        ValueLoop.Step sum = deferred.get(register);
        if (sum == null) {
            number(register);
        } else {
            sumDoubles(sum);
        }
    }

    private void sumDoubles(ValueLoop.Step sum) {
        sumDoubles(sum.left());
        sumDoubles(sum.right());
        code.emit(sum.opcode() == ValueLoop.ADD ? JvmCode.DADD : JvmCode.DSUB);
    }

    /** Store the outcome of a test. */
    private void test(ValueLoop.Step step) {
        JvmCode.Label end = new JvmCode.Label();
        code.push(1).store(int.class, condition);
        branch(step.site(), step.left(), step.right(), step.expected(), end);
        code.push(0).store(int.class, condition);
        code.bind(end);
        code.load(int.class, condition);
        if (step.unboxed()) {
            store(int.class, step.output());
        } else {
            code.invoke(TO_BOOLEAN);
            keepResult(step, false);
        }
    }

    /** Push the reference of a register. */
    private JvmCode value(int register) {
        return code.load(JSValue.class, values[register]);
    }

    /**
     * Generate the code of a plan. {@link CompiledLoop#of} handles the errors that this can end with.
     *
     * @return null when HotSpot would not compile the code
     */
    static CompiledLoop compile(ValueLoop plan, ValueLoop.Batch batch, JSValue[] samples, boolean integers)
            throws IllegalAccessException {
        CompiledLoop loop = new LoopCompiler(plan, batch, samples, integers, false).generate();
        return loop != null ? loop : new LoopCompiler(plan, batch, samples, integers, true).generate();
    }

    /** Convert the number on the operand stack to a form that can hold it, or to a 32-bit integer. */
    private static JvmCode convert(JvmCode code, Class<?> from, Class<?> to) {
        if (from == to) {
            return code;
        }
        if (from == int.class) {
            return code.emit(to == long.class ? JvmCode.I2L : JvmCode.I2D);
        }
        if (from == long.class) {
            return code.emit(to == int.class ? JvmCode.L2I : JvmCode.L2D);
        }
        if (to != int.class) {
            throw new AssertionError(to);
        }
        return code.invoke(INT32);
    }

    /** Whether a step reads a number from its receiver, by way of an unboxed number if it needs one. */
    static boolean isNumberMethod(ValueLoop.Step step) {
        return step.opcode() == ValueLoop.CALL && step.intrinsic() instanceof NumberMethod method
                && (method.arity() == 0 || step.unboxed()) && isNumeric(step);
    }

    /** Whether only the number that a step gives has readers, so that the step need not create an object for it. */
    private static boolean isNumeric(ValueLoop.Step step) {
        return step.toNumber() && !step.toValue();
    }

    /** Whether a receiver is a plain object, which has its elements in a store of their own. */
    private static boolean isPlain(JSValue sample) {
        return sample != null && sample.getClass() == JSObject.class;
    }

    /**
     * Jump if the operand stack has a number, or if it has what stands for the lack of one. This is
     * {@link JSArray#isDenseNumber}, whose branch HotSpot would only profile once for all loops.
     */
    static void jumpIfNumber(JvmCode code, boolean expected, JvmCode.Label target) {
        code.invoke(BITS_OF_DOUBLE).push(JSArray.HOLE_BITS).emit(JvmCode.LCMP)
                .jump(expected ? JvmCode.IFNE : JvmCode.IFEQ, target);
    }

    /** The method that computes the functions of a form. */
    private static JvmClass.Member memberOf(NumberFunction.Form form) {
        Class<?>[] types = new Class<?>[form.arity];
        Arrays.fill(types, form.operand);
        return JvmClass.Member.method(form.type, form.method, form.result, types);
    }

    private static int[] newSlots(int count) {
        int[] slots = new int[count];
        Arrays.fill(slots, UNUSED);
        return slots;
    }

    /** The remainder of a division, without a call into the JVM for two positive integers. */
    static double remainder(double dividend, double divisor) {
        int integer = (int) dividend;
        int other = (int) divisor;
        // The remainder has the sign of the dividend, also if it is zero.
        return integer == dividend && integer > 0 && other == divisor && other > 0
                ? integer % other
                : dividend % divisor;
    }

    /** The method that a call finds, or null when it is not one that the plan can run under the contract. */
    static JSNativeCallback.Pure resolve(JSContext context, JSPropertyCache field, JSValue receiver,
            JSNativeCallback.Contract contract) {
        return field.get(context, receiver) instanceof JSNativeFunction function
                ? function.getPureCallback(context, contract)
                : null;
    }

    static JSNativeCallback.Pure resolve(JSContext context, JSValue callee) {
        return callee instanceof JSNativeFunction function ? function.getPureCallback(context) : null;
    }

    private static Class<?> widest(Class<?> first, Class<?> second) {
        return first == double.class || second == double.class
                ? double.class
                : first == long.class || second == long.class ? long.class : int.class;
    }

    static boolean writesValue(ValueLoop.Step step) {
        return step.opcode() == ValueLoop.BOX || step.opcode() == BranchingValueLoop.COPY || step.toValue();
    }

    /**
     * What can happen before each step of an iteration. A jump back leads to the header of a loop inside, where no
     * store waits that did not on the way into the loop. So one pass finds out.
     */
    static final class Flow {
        /** The stores that wait for the end of the iteration on every path to a step. */
        private final BitSet[] certain;
        /** Where the jumps lead. */
        final JvmCode.Label[] labels;
        /** The stores that wait on some path to a step. A step that no path reaches has none. */
        private final BitSet[] possible;
        private final ValueLoop.Step[] steps;

        Flow(ValueLoop.Step[] steps) {
            this.steps = steps;
            certain = new BitSet[steps.length + 1];
            possible = new BitSet[steps.length + 1];
            labels = new JvmCode.Label[steps.length + 1];
            reach(0, new BitSet(), new BitSet());
            for (int i = 0; i < steps.length; i++) {
                if (possible[i] == null) {
                    continue;
                }
                BitSet certain = this.certain[i];
                BitSet possible = this.possible[i];
                if (isJump(steps[i])) {
                    int target = steps[i].output() + 1;
                    if (labels[target] == null) {
                        labels[target] = new JvmCode.Label();
                    }
                    if (target > i) {
                        reach(target, certain, possible);
                    }
                }
                switch (steps[i].opcode()) {
                    case BranchingValueLoop.EXIT, BranchingValueLoop.JUMP -> {
                        continue;
                    }
                    case GeneralValueLoop.COMMIT -> {
                        certain = new BitSet();
                        possible = certain;
                    }
                    case GeneralValueLoop.LINK, GeneralValueLoop.PUT_ELEMENT, GeneralValueLoop.PUT_ITEM,
                            GeneralValueLoop.PUT_VALUE -> {
                        certain = (BitSet) certain.clone();
                        possible = (BitSet) possible.clone();
                        certain.set(i);
                        possible.set(i);
                    }
                    default -> {
                    }
                }
                reach(i + 1, certain, possible);
            }
        }

        BitSet certain(int index) {
            return certain[index];
        }

        /** Whether a step can continue somewhere else than at the next one. */
        boolean endsBlock(int index) {
            return steps[index].opcode() == BranchingValueLoop.EXIT || steps[index].opcode() == LoopNest.HEADER
                    || isJump(steps[index]);
        }

        /**
         * Whether nothing can stop an iteration between a store and its end, and it makes no other one. The store need
         * not be checked beforehand then.
         */
        boolean isAlone(int store) {
            return steps[store + 1].opcode() == GeneralValueLoop.COMMIT && labels[store + 1] == null
                    && possible[store + 1].cardinality() == 1;
        }

        /** Whether the end of an iteration has to find out if it came by a store. */
        boolean isOptional(int store) {
            for (int i = store + 1; i < steps.length; i++) {
                if (steps[i].opcode() == GeneralValueLoop.COMMIT && possible[i] != null && possible[i].get(store)
                        && !certain[i].get(store)) {
                    return true;
                }
            }
            return false;
        }

        boolean isReached(int index) {
            return possible[index] != null;
        }

        BitSet possible(int index) {
            return possible[index];
        }

        private void reach(int index, BitSet certain, BitSet possible) {
            if (this.possible[index] == null) {
                this.certain[index] = (BitSet) certain.clone();
                this.possible[index] = (BitSet) possible.clone();
            } else {
                this.certain[index].and(certain);
                this.possible[index].or(possible);
            }
        }

        JvmCode.Label target(int jump) {
            return labels[steps[jump].output() + 1];
        }

        private static boolean isJump(ValueLoop.Step step) {
            return switch (step.opcode()) {
                case BranchingValueLoop.EQUAL, BranchingValueLoop.JUMP, BranchingValueLoop.LESS,
                        BranchingValueLoop.LESS_EQUAL, BranchingValueLoop.NONZERO, BranchingValueLoop.NULLISH,
                        BranchingValueLoop.SAME, BranchingValueLoop.TRUTHY, BranchingValueLoop.UNDETECTABLE ->
                    true;
                default -> false;
            };
        }
    }

    /** An operand of a sum, which can stand behind a minus sign. */
    private record Term(int register, boolean negative) {
    }
}
