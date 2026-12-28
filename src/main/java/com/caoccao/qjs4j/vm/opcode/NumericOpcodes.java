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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.utils.ExponentialFunctions;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

import java.math.BigInteger;

/** Arithmetic, bitwise and comparison instructions on Number and BigInt operands. */
public final class NumericOpcodes {
    private static final JSBigInt BIGINT_ZERO = new JSBigInt(0);

    private NumericOpcodes() {
    }

    private static JSValue bigIntArithmetic(VirtualMachine vm, Opcode op, JSBigInt left, JSBigInt right) {
        switch (op) {
            case MUL :
                return left.multiply(right);
            case SUB :
                return left.subtract(right);
            case DIV :
            case MOD :
                if (right.equals(BIGINT_ZERO)) {
                    vm.pendingException = vm.context.throwRangeError("Division by zero");
                    return JSUndefined.INSTANCE;
                }
                return op == Opcode.DIV ? left.divide(right) : left.remainder(right);
            case POW :
                BigInteger exponent = right.value();
                if (exponent.signum() < 0) {
                    vm.pendingException = vm.context.throwRangeError("Exponent must be positive");
                    return JSUndefined.INSTANCE;
                }
                if (exponent.bitLength() > 31) {
                    vm.pendingException = vm.context.throwRangeError("Maximum BigInt size exceeded");
                    return JSUndefined.INSTANCE;
                }
                return left.power(right);
            default :
                throw new IllegalArgumentException("Unexpected arithmetic opcode " + op);
        }
    }

    private static int bitwiseInt(Opcode op, int left, int right) {
        return switch (op) {
            case AND -> left & right;
            case OR -> left | right;
            case XOR -> left ^ right;
            default -> throw new IllegalArgumentException(op.name());
        };
    }

    private static void bitwiseOperands(Opcode op, StackFrame frame, JSValue left, JSValue right) {
        VirtualMachine vm = frame.virtualMachine;
        CallStack stack = vm.valueStack;
        stack.stackTop = frame.sp;
        stack.pop();
        stack.pop();
        VirtualMachine.NumericPair pair;
        try {
            pair = vm.numericPair(left, right);
        } catch (JSVirtualMachineException e) {
            captureVmExceptionAsPending(frame, e);
            pair = null;
        }
        if (pair == null || vm.pendingException != null) {
            stack.push(JSUndefined.INSTANCE);
        } else if (pair.bigInt()) {
            JSBigInt a = (JSBigInt) pair.left();
            JSBigInt b = (JSBigInt) pair.right();
            stack.push(switch (op) {
                case AND -> a.and(b);
                case OR -> a.or(b);
                case XOR -> a.xor(b);
                default -> throw new IllegalArgumentException(op.name());
            });
        } else {
            stack.push(JSNumber.of(bitwiseInt(op, JSTypeConversions.toInt32(vm.context, pair.left()),
                    JSTypeConversions.toInt32(vm.context, pair.right()))));
        }
        frame.sp = stack.stackTop;
    }

    private static void captureJavaScriptException(StackFrame frame, JSException exception) {
        JSValue error = exception.getErrorValue();
        if (error == null) {
            String message = exception.getMessage();
            error = frame.virtualMachine.context.throwError("Error", message == null ? "Unhandled exception" : message);
        }
        frame.setErrorAsPending(error);
    }

    private static void captureVmExceptionAsPending(StackFrame frame, JSVirtualMachineException e) {
        JSValue errorValue = e.getJsValue() != null ? e.getJsValue() : e.getJsError();
        if (errorValue != null) {
            frame.virtualMachine.pendingException = errorValue;
        } else {
            frame.setErrorAsPending(
                    frame.virtualMachine.context.throwError(e.getMessage() != null ? e.getMessage() : "Unknown error"));
        }
    }

    /**
     * Two signed 32-bit operands produce a magnitude at most 2^62, so Long.MIN_VALUE can signal an unsupported
     * operation. Widen before division as well, since Integer.MIN_VALUE / -1 must produce 2147483648.
     */
    public static long compactBigInt(int opcode, int left, int right) {
        return switch (opcode) {
            case OpcodeCodes.ADD -> (long) left + right;
            case OpcodeCodes.SUB -> (long) left - right;
            case OpcodeCodes.MUL -> (long) left * right;
            case OpcodeCodes.DIV -> right == 0 ? Long.MIN_VALUE : (long) left / right;
            case OpcodeCodes.MOD -> right == 0 ? Long.MIN_VALUE : left % right;
            case OpcodeCodes.AND -> left & right;
            case OpcodeCodes.OR -> left | right;
            case OpcodeCodes.XOR -> left ^ right;
            default -> Long.MIN_VALUE;
        };
    }

    private static void compareRelational(Opcode op, StackFrame frame, boolean reverse, boolean inclusive) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        if (stack[sp - 2] instanceof JSNumber left && stack[sp - 1] instanceof JSNumber right) {
            double x = reverse ? right.value() : left.value();
            double y = reverse ? left.value() : right.value();
            stack[sp - 2] = JSBoolean.valueOf(inclusive ? x >= y : x < y);
            frame.sp = sp - 1;
        } else {
            compareRelationalOperands(frame, reverse, inclusive);
        }
        frame.advance(op);
    }

    private static void compareRelationalOperands(StackFrame frame, boolean reverse, boolean negate) {
        VirtualMachine vm = frame.virtualMachine;
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        try {
            // Reversing the comparison still coerces the original left operand first.
            JSTypeConversions.RelationalComparisonResult result = reverse
                    ? JSTypeConversions.lessThanResult(vm.context, right, left, false)
                    : JSTypeConversions.lessThanResult(vm.context, left, right);
            vm.capturePendingException();
            JSTypeConversions.RelationalComparisonResult expected = negate
                    ? JSTypeConversions.RelationalComparisonResult.FALSE
                    : JSTypeConversions.RelationalComparisonResult.TRUE;
            operandStack
                    .push(vm.pendingException == null ? JSBoolean.valueOf(result == expected) : JSUndefined.INSTANCE);
        } catch (JSVirtualMachineException e) {
            vm.captureVMException(e);
            operandStack.push(JSUndefined.INSTANCE);
        }
        frame.sp = operandStack.stackTop;
    }

    /** Stack: left right -> result, for primitives of which one is a string. Return false to leave them there. */
    private static boolean concatenate(StackFrame frame, JSValue left, JSValue right) {
        VirtualMachine vm = frame.virtualMachine;
        if (vm.pendingException != null || vm.context.hasPendingException()) {
            return false;
        }
        JSString text = JSString.tryConcat(left, right);
        if (text == null) {
            return false;
        }
        frame.caches.recordConcatenation(frame.pc);
        frame.set(1, text);
        frame.sp--;
        return true;
    }

    static void handleAdd(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSValue rightValue = frame.peek(0);
        JSValue leftValue = frame.peek(1);
        if (leftValue instanceof JSNumber leftNumber && rightValue instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(leftNumber.value() + rightNumber.value()));
            frame.sp--;
        } else if (leftValue instanceof JSBigInt left && rightValue instanceof JSBigInt right
                && frame.virtualMachine.pendingException == null
                && !frame.virtualMachine.context.hasPendingException()) {
            frame.set(1, left.add(right));
            frame.sp--;
        } else if (!concatenate(frame, leftValue, rightValue)) {
            frame.virtualMachine.valueStack.stackTop = sp;
            JSValue right = frame.virtualMachine.valueStack.pop();
            JSValue left = frame.virtualMachine.valueStack.pop();
            try {
                frame.virtualMachine.valueStack.push(frame.virtualMachine.addValues(left, right));
                if (frame.capturePendingException()) {
                    frame.virtualMachine.valueStack.pop();
                    frame.virtualMachine.valueStack.push(JSUndefined.INSTANCE);
                }
            } catch (JSVirtualMachineException e) {
                frame.virtualMachine.captureVMException(e);
                frame.virtualMachine.valueStack.push(JSUndefined.INSTANCE);
            } catch (JSException e) {
                captureJavaScriptException(frame, e);
                frame.virtualMachine.valueStack.push(JSUndefined.INSTANCE);
            } catch (JSErrorException e) {
                frame.setErrorAsPending(frame.virtualMachine.context.throwError(e));
                frame.virtualMachine.valueStack.push(JSUndefined.INSTANCE);
            }
            frame.sp = frame.virtualMachine.valueStack.stackTop;
        }
        frame.advance(op);
    }

    static void handleAddLoc(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int localIndex = frame.instructions[pc + 1] & 0xFF;
        JSValue rightValue = frame.pop();
        JSValue leftValue = frame.locals[localIndex];
        try {
            frame.locals[localIndex] = frame.virtualMachine.addValues(leftValue, rightValue);
            frame.capturePendingException();
        } catch (JSVirtualMachineException e) {
            frame.virtualMachine.captureVMException(e);
        } catch (JSException e) {
            captureJavaScriptException(frame, e);
        } catch (JSErrorException e) {
            frame.setErrorAsPending(frame.virtualMachine.context.throwError(e));
        }
        frame.pc = pc + op.getSize();
    }

    static void handleAnd(Opcode op, StackFrame frame) {
        JSValue left = frame.peek(1);
        JSValue right = frame.peek(0);
        if (left instanceof JSNumber a && right instanceof JSNumber b) {
            frame.set(1, JSNumber.of(JSTypeConversions.toInt32(a.value()) & JSTypeConversions.toInt32(b.value())));
            frame.sp--;
        } else {
            bitwiseOperands(op, frame, left, right);
        }
        frame.pc++;
    }

    static void handleDec(Opcode op, StackFrame frame) {
        incrementTop(op, frame, -1);
    }

    static void handleDecLoc(Opcode op, StackFrame frame) {
        incrementLocal(op, frame, -1);
    }

    static void handleDiv(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (stack[sp - 2] instanceof JSNumber dividend && stack[sp - 1] instanceof JSNumber divisor
                && frame.virtualMachine.pendingException == null
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = JSNumber.of(dividend.value() / divisor.value());
            frame.sp = sp - 1;
            frame.pc++;
            return;
        }

        numericOperands(op, frame);
    }

    static void handleEq(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (stack[sp - 2] instanceof JSNumber x && stack[sp - 1] instanceof JSNumber y
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = JSBoolean.valueOf(x.value() == y.value());
            frame.sp = sp - 1;
            frame.pc++;
            return;
        }

        frame.beginStackOpcode();
        JSValue right = frame.virtualMachine.valueStack.pop();
        JSValue left = frame.virtualMachine.valueStack.pop();
        boolean result = JSTypeConversions.abstractEquals(frame.virtualMachine.context, left, right);
        if (frame.capturePendingException()) {
            frame.sp = frame.virtualMachine.valueStack.stackTop;
            return;
        }
        frame.virtualMachine.valueStack.push(JSBoolean.valueOf(result));
        frame.finishStackOpcode(op);
    }

    static void handleGt(Opcode op, StackFrame frame) {
        compareRelational(op, frame, true, false);
    }

    static void handleGte(Opcode op, StackFrame frame) {
        compareRelational(op, frame, false, true);
    }

    static void handleInc(Opcode op, StackFrame frame) {
        incrementTop(op, frame, 1);
    }

    static void handleIncLoc(Opcode op, StackFrame frame) {
        incrementLocal(op, frame, 1);
    }

    static void handleLt(Opcode op, StackFrame frame) {
        compareRelational(op, frame, false, false);
    }

    static void handleLte(Opcode op, StackFrame frame) {
        compareRelational(op, frame, true, true);
    }

    static void handleMod(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (stack[sp - 2] instanceof JSNumber dividend && stack[sp - 1] instanceof JSNumber divisor
                && frame.virtualMachine.pendingException == null
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = remainder(dividend.value(), divisor.value());
            frame.sp = sp - 1;
            frame.pc++;
            return;
        }

        numericOperands(op, frame);
    }

    static void handleMul(Opcode op, StackFrame frame) {
        JSValue rightValue = frame.peek(0);
        JSValue leftValue = frame.peek(1);
        if (leftValue instanceof JSNumber leftNumber && rightValue instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(leftNumber.value() * rightNumber.value()));
            frame.sp--;
            frame.pc++;
            return;
        }
        numericOperands(op, frame);
    }

    static void handleNeg(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSValue numeric = frame.virtualMachine.toNumericValue(operand);
        if (numeric instanceof JSBigInt bigInt) {
            operandStack.push(BIGINT_ZERO.subtract(bigInt));
        } else {
            operandStack.push(JSNumber.of(-((JSNumber) numeric).value()));
        }
        frame.finishStackOpcode(op);
    }

    static void handleNeq(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (stack[sp - 2] instanceof JSNumber x && stack[sp - 1] instanceof JSNumber y
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = JSBoolean.valueOf(x.value() != y.value());
            frame.sp = sp - 1;
            frame.pc++;
            return;
        }

        frame.beginStackOpcode();
        JSValue right = frame.virtualMachine.valueStack.pop();
        JSValue left = frame.virtualMachine.valueStack.pop();
        boolean result = JSTypeConversions.abstractEquals(frame.virtualMachine.context, left, right);
        if (frame.capturePendingException()) {
            frame.sp = frame.virtualMachine.valueStack.stackTop;
            return;
        }
        frame.virtualMachine.valueStack.push(JSBoolean.valueOf(!result));
        frame.finishStackOpcode(op);
    }

    static void handleNot(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSValue numeric;
        try {
            numeric = frame.virtualMachine.toNumericValue(operand);
        } catch (JSVirtualMachineException e) {
            captureVmExceptionAsPending(frame, e);
            numeric = null;
        }
        if (numeric == null) {
            operandStack.push(JSUndefined.INSTANCE);
        } else if (frame.virtualMachine.pendingException != null) {
            operandStack.push(JSUndefined.INSTANCE);
        } else if (numeric instanceof JSBigInt bigInt) {
            operandStack.push(bigInt.not());
        } else {
            int result = ~JSTypeConversions.toInt32(frame.virtualMachine.context, numeric);
            operandStack.push(JSNumber.of(result));
        }
        frame.finishStackOpcode(op);
    }

    static void handleOr(Opcode op, StackFrame frame) {
        JSValue left = frame.peek(1);
        JSValue right = frame.peek(0);
        if (left instanceof JSNumber a && right instanceof JSNumber b) {
            frame.set(1, JSNumber.of(JSTypeConversions.toInt32(a.value()) | JSTypeConversions.toInt32(b.value())));
            frame.sp--;
        } else {
            bitwiseOperands(op, frame, left, right);
        }
        frame.pc++;
    }

    static void handlePlus(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSNumber result = JSTypeConversions.toNumber(frame.virtualMachine.context, operand);
        frame.virtualMachine.capturePendingException();
        operandStack.push(result);
        frame.finishStackOpcode(op);
    }

    static void handlePostDec(Opcode op, StackFrame frame) {
        postIncrement(op, frame, -1);
    }

    static void handlePostInc(Opcode op, StackFrame frame) {
        postIncrement(op, frame, 1);
    }

    static void handlePow(Opcode op, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (sp >= 2 && stack[sp - 2] instanceof JSNumber base && stack[sp - 1] instanceof JSNumber exponent
                && frame.virtualMachine.pendingException == null
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = JSNumber.of(ExponentialFunctions.pow(base.value(), exponent.value()));
            frame.sp = sp - 1;
            frame.pc++;
            return;
        }
        numericOperands(op, frame);
    }

    static void handleSar(Opcode op, StackFrame frame) {
        shiftSigned(op, frame, false);
    }

    static void handleShl(Opcode op, StackFrame frame) {
        shiftSigned(op, frame, true);
    }

    static void handleShr(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = vm.valueStack.stack;
        int sp = frame.sp;
        if (stack[sp - 2] instanceof JSNumber left && stack[sp - 1] instanceof JSNumber right) {
            stack[sp - 2] = unsignedShift(left, right);
            frame.sp = sp - 1;
            frame.advance(op);
            return;
        }

        vm.valueStack.stackTop = sp;
        JSValue right = vm.valueStack.pop();
        JSValue left = vm.valueStack.pop();
        JSValue leftNumeric = unsignedShiftOperand(vm, left);
        JSValue rightNumeric = leftNumeric != null && vm.pendingException == null
                ? unsignedShiftOperand(vm, right)
                : null;
        JSValue result = JSUndefined.INSTANCE;
        if (vm.pendingException == null) {
            if (leftNumeric instanceof JSBigInt || rightNumeric instanceof JSBigInt) {
                frame.raiseTypeError(leftNumeric instanceof JSBigInt && rightNumeric instanceof JSBigInt
                        ? "BigInts have no unsigned right shift, use >> instead"
                        : "Cannot mix BigInt and other types, use explicit conversions");
            } else if (leftNumeric instanceof JSNumber x && rightNumeric instanceof JSNumber y) {
                result = unsignedShift(x, y);
            }
        }
        vm.valueStack.push(result);
        frame.finishStackOpcode(op);
    }

    static void handleStrictEq(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        boolean result = JSTypeConversions.strictEquals(left, right);
        operandStack.push(JSBoolean.valueOf(result));
        frame.finishStackOpcode(op);
    }

    static void handleStrictNeq(Opcode op, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        boolean result = JSTypeConversions.strictEquals(left, right);
        operandStack.push(JSBoolean.valueOf(!result));
        frame.finishStackOpcode(op);
    }

    static void handleSub(Opcode op, StackFrame frame) {
        JSValue rightValue = frame.peek(0);
        JSValue leftValue = frame.peek(1);
        if (leftValue instanceof JSNumber leftNumber && rightValue instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(leftNumber.value() - rightNumber.value()));
            frame.sp--;
            frame.pc++;
            return;
        }
        numericOperands(op, frame);
    }

    static void handleXor(Opcode op, StackFrame frame) {
        JSValue left = frame.peek(1);
        JSValue right = frame.peek(0);
        if (left instanceof JSNumber a && right instanceof JSNumber b) {
            frame.set(1, JSNumber.of(JSTypeConversions.toInt32(a.value()) ^ JSTypeConversions.toInt32(b.value())));
            frame.sp--;
        } else {
            bitwiseOperands(op, frame, left, right);
        }
        frame.pc++;
    }

    private static void incrementLocal(Opcode op, StackFrame frame, int delta) {
        int pc = frame.pc;
        int localIndex = frame.instructions[pc + 1] & 0xFF;
        JSValue localValue = frame.locals[localIndex];
        frame.locals[localIndex] = frame.virtualMachine.incrementValue(localValue, delta);
        frame.pc = pc + op.getSize();
    }

    private static void incrementTop(Opcode op, StackFrame frame, int delta) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        operandStack.push(frame.virtualMachine.incrementValue(operand, delta));
        frame.finishStackOpcode(op);
    }

    private static void numericOperands(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (sp >= 2 && stack[sp - 2] instanceof JSBigInt left && stack[sp - 1] instanceof JSBigInt right
                && vm.pendingException == null && !vm.context.hasPendingException()) {
            stack[sp - 2] = bigIntArithmetic(vm, op, left, right);
            frame.sp = sp - 1;
            frame.advance(op);
            return;
        }
        frame.beginStackOpcode();
        JSValue right = vm.valueStack.pop();
        JSValue left = vm.valueStack.pop();
        VirtualMachine.NumericPair pair = vm.numericPair(left, right);
        JSValue result = JSUndefined.INSTANCE;
        if (pair != null) {
            if (pair.bigInt()) {
                result = bigIntArithmetic(vm, op, (JSBigInt) pair.left(), (JSBigInt) pair.right());
            } else {
                double x = ((JSNumber) pair.left()).value();
                double y = ((JSNumber) pair.right()).value();
                result = JSNumber.of(switch (op) {
                    case MUL -> x * y;
                    case SUB -> x - y;
                    case DIV -> x / y;
                    case MOD -> x % y;
                    case POW -> ExponentialFunctions.pow(x, y);
                    default -> throw new IllegalArgumentException("Unexpected arithmetic opcode " + op);
                });
            }
        }
        vm.valueStack.push(result);
        frame.finishStackOpcode(op);
    }

    private static void postIncrement(Opcode op, StackFrame frame, int delta) {
        if (frame.peek(0) instanceof JSNumber number) {
            frame.push(JSNumber.of(number.value() + delta));
            frame.advance(op);
            return;
        }
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSValue oldValue = frame.virtualMachine.toNumericValue(operand);
        operandStack.push(oldValue);
        operandStack.push(frame.virtualMachine.incrementNumericValue(oldValue, delta));
        frame.finishStackOpcode(op);
    }

    public static JSNumber remainder(double x, double y) {
        // Positive integer operands give the same remainder under integer and floating-point division.
        // All zero and negative dividends use floating point to preserve the sign of zero.
        int a = (int) x;
        int b = (int) y;
        if (a > 0 && b > 0 && x == a && y == b) {
            return JSNumber.of(a % b);
        }
        return JSNumber.of(x % y);
    }

    private static void shiftSigned(Opcode op, StackFrame frame, boolean leftShift) {
        int sp = frame.sp;
        JSValue rightValue = frame.peek(0);
        JSValue leftValue = frame.peek(1);
        if (leftValue instanceof JSNumber leftNumber && rightValue instanceof JSNumber rightNumber) {
            int leftInt = JSTypeConversions.toInt32(leftNumber.value());
            int rightInt = JSTypeConversions.toInt32(rightNumber.value());
            frame.set(1, JSNumber.of(leftShift ? leftInt << rightInt : leftInt >> rightInt));
            frame.sp--;
        } else {
            frame.virtualMachine.valueStack.stackTop = sp;
            JSValue right = frame.virtualMachine.valueStack.pop();
            JSValue left = frame.virtualMachine.valueStack.pop();
            VirtualMachine.NumericPair pair = frame.virtualMachine.numericPair(left, right);
            if (pair == null) {
                frame.virtualMachine.valueStack.push(JSUndefined.INSTANCE);
            } else if (pair.bigInt()) {
                frame.virtualMachine.valueStack.push(
                        frame.virtualMachine.shiftBigInt((JSBigInt) pair.left(), (JSBigInt) pair.right(), leftShift));
            } else {
                int leftInt = JSTypeConversions.toInt32(frame.virtualMachine.context, pair.left());
                int rightInt = JSTypeConversions.toInt32(frame.virtualMachine.context, pair.right());
                frame.virtualMachine.valueStack
                        .push(JSNumber.of(leftShift ? leftInt << rightInt : leftInt >> rightInt));
            }
            frame.sp = frame.virtualMachine.valueStack.stackTop;
        }
        frame.advance(op);
    }

    private static JSNumber unsignedShift(JSNumber left, JSNumber right) {
        return JSNumber.of(Integer
                .toUnsignedLong(JSTypeConversions.toInt32(left.value()) >>> JSTypeConversions.toInt32(right.value())));
    }

    private static JSValue unsignedShiftOperand(VirtualMachine vm, JSValue value) {
        JSValue primitive;
        try {
            primitive = JSTypeConversions.toPrimitive(vm.context, value, JSTypeConversions.PreferredType.NUMBER);
        } catch (JSVirtualMachineException e) {
            vm.captureVMException(e);
            return null;
        } catch (JSException e) {
            vm.pendingException = e.getErrorValue() != null
                    ? e.getErrorValue()
                    : vm.context.throwError(e.getMessage() != null ? e.getMessage() : "toPrimitive");
            return null;
        }
        if (primitive == null || vm.pendingException != null || primitive instanceof JSBigInt) {
            return primitive;
        }
        JSValue number = JSTypeConversions.toNumber(vm.context, primitive);
        vm.capturePendingException();
        return number;
    }
}
