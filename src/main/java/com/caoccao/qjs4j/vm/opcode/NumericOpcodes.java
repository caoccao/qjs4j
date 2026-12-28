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

    private static JSValue bigIntArithmetic(VirtualMachine virtualMachine, Opcode opcode, JSBigInt left,
            JSBigInt right) {
        switch (opcode) {
            case MUL :
                return left.multiply(right);
            case SUB :
                return left.subtract(right);
            case DIV :
            case MOD :
                if (right.equals(BIGINT_ZERO)) {
                    virtualMachine.pendingException = virtualMachine.context.throwRangeError("Division by zero");
                    return JSUndefined.INSTANCE;
                }
                return opcode == Opcode.DIV ? left.divide(right) : left.remainder(right);
            case POW :
                BigInteger exponent = right.value();
                if (exponent.signum() < 0) {
                    virtualMachine.pendingException = virtualMachine.context
                            .throwRangeError("Exponent must be positive");
                    return JSUndefined.INSTANCE;
                }
                if (exponent.bitLength() > 31) {
                    virtualMachine.pendingException = virtualMachine.context
                            .throwRangeError("Maximum BigInt size exceeded");
                    return JSUndefined.INSTANCE;
                }
                return left.power(right);
            default :
                throw new IllegalArgumentException("Unexpected arithmetic opcode " + opcode);
        }
    }

    private static int bitwiseInt(Opcode opcode, int left, int right) {
        return switch (opcode) {
            case AND -> left & right;
            case OR -> left | right;
            case XOR -> left ^ right;
            default -> throw new IllegalArgumentException(opcode.name());
        };
    }

    private static void bitwiseOperands(Opcode opcode, StackFrame frame, JSValue left, JSValue right) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        CallStack stack = virtualMachine.valueStack;
        stack.stackTop = frame.sp;
        stack.pop();
        stack.pop();
        VirtualMachine.NumericPair pair;
        try {
            pair = virtualMachine.numericPair(left, right);
        } catch (JSVirtualMachineException e) {
            captureVmExceptionAsPending(frame, e);
            pair = null;
        }
        if (pair == null || virtualMachine.pendingException != null) {
            stack.push(JSUndefined.INSTANCE);
        } else if (pair.bigInt()) {
            JSBigInt leftBigInt = (JSBigInt) pair.left();
            JSBigInt rightBigInt = (JSBigInt) pair.right();
            stack.push(switch (opcode) {
                case AND -> leftBigInt.and(rightBigInt);
                case OR -> leftBigInt.or(rightBigInt);
                case XOR -> leftBigInt.xor(rightBigInt);
                default -> throw new IllegalArgumentException(opcode.name());
            });
        } else {
            stack.push(JSNumber.of(bitwiseInt(opcode, JSTypeConversions.toInt32(virtualMachine.context, pair.left()),
                    JSTypeConversions.toInt32(virtualMachine.context, pair.right()))));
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

    private static void captureVmExceptionAsPending(StackFrame frame, JSVirtualMachineException exception) {
        JSValue errorValue = exception.getJsValue() != null ? exception.getJsValue() : exception.getJsError();
        if (errorValue != null) {
            frame.virtualMachine.pendingException = errorValue;
        } else {
            frame.setErrorAsPending(frame.virtualMachine.context
                    .throwError(exception.getMessage() != null ? exception.getMessage() : "Unknown error"));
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

    private static void compareRelational(Opcode opcode, StackFrame frame, boolean reverse, boolean inclusive) {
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
        frame.advance(opcode);
    }

    private static void compareRelationalOperands(StackFrame frame, boolean reverse, boolean negate) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        try {
            // Reversing the comparison still coerces the original left operand first.
            JSTypeConversions.RelationalComparisonResult result = reverse
                    ? JSTypeConversions.lessThanResult(virtualMachine.context, right, left, false)
                    : JSTypeConversions.lessThanResult(virtualMachine.context, left, right);
            virtualMachine.capturePendingException();
            JSTypeConversions.RelationalComparisonResult expected = negate
                    ? JSTypeConversions.RelationalComparisonResult.FALSE
                    : JSTypeConversions.RelationalComparisonResult.TRUE;
            operandStack.push(virtualMachine.pendingException == null
                    ? JSBoolean.valueOf(result == expected)
                    : JSUndefined.INSTANCE);
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            operandStack.push(JSUndefined.INSTANCE);
        }
        frame.sp = operandStack.stackTop;
    }

    /** Stack: left right -> result, for primitives of which one is a string. Return false to leave them there. */
    private static boolean concatenate(StackFrame frame, JSValue left, JSValue right) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        if (virtualMachine.pendingException != null || virtualMachine.context.hasPendingException()) {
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

    static void handleAdd(Opcode opcode, StackFrame frame) {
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
        frame.advance(opcode);
    }

    static void handleAddLoc(Opcode opcode, StackFrame frame) {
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
        frame.pc = pc + opcode.getSize();
    }

    static void handleAnd(Opcode opcode, StackFrame frame) {
        JSValue left = frame.peek(1);
        JSValue right = frame.peek(0);
        if (left instanceof JSNumber leftNumber && right instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(
                    JSTypeConversions.toInt32(leftNumber.value()) & JSTypeConversions.toInt32(rightNumber.value())));
            frame.sp--;
        } else {
            bitwiseOperands(opcode, frame, left, right);
        }
        frame.pc++;
    }

    static void handleDec(Opcode opcode, StackFrame frame) {
        incrementTop(opcode, frame, -1);
    }

    static void handleDecLoc(Opcode opcode, StackFrame frame) {
        incrementLocal(opcode, frame, -1);
    }

    static void handleDiv(Opcode opcode, StackFrame frame) {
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

        numericOperands(opcode, frame);
    }

    static void handleEq(Opcode opcode, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (stack[sp - 2] instanceof JSNumber leftNumber && stack[sp - 1] instanceof JSNumber rightNumber
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = JSBoolean.valueOf(leftNumber.value() == rightNumber.value());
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
        frame.finishStackOpcode(opcode);
    }

    static void handleGt(Opcode opcode, StackFrame frame) {
        compareRelational(opcode, frame, true, false);
    }

    static void handleGte(Opcode opcode, StackFrame frame) {
        compareRelational(opcode, frame, false, true);
    }

    static void handleInc(Opcode opcode, StackFrame frame) {
        incrementTop(opcode, frame, 1);
    }

    static void handleIncLoc(Opcode opcode, StackFrame frame) {
        incrementLocal(opcode, frame, 1);
    }

    static void handleLt(Opcode opcode, StackFrame frame) {
        compareRelational(opcode, frame, false, false);
    }

    static void handleLte(Opcode opcode, StackFrame frame) {
        compareRelational(opcode, frame, true, true);
    }

    static void handleMod(Opcode opcode, StackFrame frame) {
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

        numericOperands(opcode, frame);
    }

    static void handleMul(Opcode opcode, StackFrame frame) {
        JSValue rightValue = frame.peek(0);
        JSValue leftValue = frame.peek(1);
        if (leftValue instanceof JSNumber leftNumber && rightValue instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(leftNumber.value() * rightNumber.value()));
            frame.sp--;
            frame.pc++;
            return;
        }
        numericOperands(opcode, frame);
    }

    static void handleNeg(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSValue numeric = frame.virtualMachine.toNumericValue(operand);
        if (numeric instanceof JSBigInt bigInt) {
            operandStack.push(BIGINT_ZERO.subtract(bigInt));
        } else {
            operandStack.push(JSNumber.of(-((JSNumber) numeric).value()));
        }
        frame.finishStackOpcode(opcode);
    }

    static void handleNeq(Opcode opcode, StackFrame frame) {
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (stack[sp - 2] instanceof JSNumber leftNumber && stack[sp - 1] instanceof JSNumber rightNumber
                && !frame.virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = JSBoolean.valueOf(leftNumber.value() != rightNumber.value());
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
        frame.finishStackOpcode(opcode);
    }

    static void handleNot(Opcode opcode, StackFrame frame) {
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
        frame.finishStackOpcode(opcode);
    }

    static void handleOr(Opcode opcode, StackFrame frame) {
        JSValue left = frame.peek(1);
        JSValue right = frame.peek(0);
        if (left instanceof JSNumber leftNumber && right instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(
                    JSTypeConversions.toInt32(leftNumber.value()) | JSTypeConversions.toInt32(rightNumber.value())));
            frame.sp--;
        } else {
            bitwiseOperands(opcode, frame, left, right);
        }
        frame.pc++;
    }

    static void handlePlus(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSNumber result = JSTypeConversions.toNumber(frame.virtualMachine.context, operand);
        frame.virtualMachine.capturePendingException();
        operandStack.push(result);
        frame.finishStackOpcode(opcode);
    }

    static void handlePostDec(Opcode opcode, StackFrame frame) {
        postIncrement(opcode, frame, -1);
    }

    static void handlePostInc(Opcode opcode, StackFrame frame) {
        postIncrement(opcode, frame, 1);
    }

    static void handlePow(Opcode opcode, StackFrame frame) {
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
        numericOperands(opcode, frame);
    }

    static void handleSar(Opcode opcode, StackFrame frame) {
        shiftSigned(opcode, frame, false);
    }

    static void handleShl(Opcode opcode, StackFrame frame) {
        shiftSigned(opcode, frame, true);
    }

    static void handleShr(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSStackValue[] stack = virtualMachine.valueStack.stack;
        int sp = frame.sp;
        if (stack[sp - 2] instanceof JSNumber left && stack[sp - 1] instanceof JSNumber right) {
            stack[sp - 2] = unsignedShift(left, right);
            frame.sp = sp - 1;
            frame.advance(opcode);
            return;
        }

        virtualMachine.valueStack.stackTop = sp;
        JSValue right = virtualMachine.valueStack.pop();
        JSValue left = virtualMachine.valueStack.pop();
        JSValue leftNumeric = unsignedShiftOperand(virtualMachine, left);
        JSValue rightNumeric = leftNumeric != null && virtualMachine.pendingException == null
                ? unsignedShiftOperand(virtualMachine, right)
                : null;
        JSValue result = JSUndefined.INSTANCE;
        if (virtualMachine.pendingException == null) {
            if (leftNumeric instanceof JSBigInt || rightNumeric instanceof JSBigInt) {
                frame.raiseTypeError(leftNumeric instanceof JSBigInt && rightNumeric instanceof JSBigInt
                        ? "BigInts have no unsigned right shift, use >> instead"
                        : "Cannot mix BigInt and other types, use explicit conversions");
            } else if (leftNumeric instanceof JSNumber leftNumber && rightNumeric instanceof JSNumber rightNumber) {
                result = unsignedShift(leftNumber, rightNumber);
            }
        }
        virtualMachine.valueStack.push(result);
        frame.finishStackOpcode(opcode);
    }

    static void handleStrictEq(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        boolean result = JSTypeConversions.strictEquals(left, right);
        operandStack.push(JSBoolean.valueOf(result));
        frame.finishStackOpcode(opcode);
    }

    static void handleStrictNeq(Opcode opcode, StackFrame frame) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue right = operandStack.pop();
        JSValue left = operandStack.pop();
        boolean result = JSTypeConversions.strictEquals(left, right);
        operandStack.push(JSBoolean.valueOf(!result));
        frame.finishStackOpcode(opcode);
    }

    static void handleSub(Opcode opcode, StackFrame frame) {
        JSValue rightValue = frame.peek(0);
        JSValue leftValue = frame.peek(1);
        if (leftValue instanceof JSNumber leftNumber && rightValue instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(leftNumber.value() - rightNumber.value()));
            frame.sp--;
            frame.pc++;
            return;
        }
        numericOperands(opcode, frame);
    }

    static void handleXor(Opcode opcode, StackFrame frame) {
        JSValue left = frame.peek(1);
        JSValue right = frame.peek(0);
        if (left instanceof JSNumber leftNumber && right instanceof JSNumber rightNumber) {
            frame.set(1, JSNumber.of(
                    JSTypeConversions.toInt32(leftNumber.value()) ^ JSTypeConversions.toInt32(rightNumber.value())));
            frame.sp--;
        } else {
            bitwiseOperands(opcode, frame, left, right);
        }
        frame.pc++;
    }

    private static void incrementLocal(Opcode opcode, StackFrame frame, int delta) {
        int pc = frame.pc;
        int localIndex = frame.instructions[pc + 1] & 0xFF;
        JSValue localValue = frame.locals[localIndex];
        frame.locals[localIndex] = frame.virtualMachine.incrementValue(localValue, delta);
        frame.pc = pc + opcode.getSize();
    }

    private static void incrementTop(Opcode opcode, StackFrame frame, int delta) {
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        operandStack.push(frame.virtualMachine.incrementValue(operand, delta));
        frame.finishStackOpcode(opcode);
    }

    private static void numericOperands(Opcode opcode, StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        int sp = frame.sp;
        JSStackValue[] stack = frame.stack();
        if (sp >= 2 && stack[sp - 2] instanceof JSBigInt left && stack[sp - 1] instanceof JSBigInt right
                && virtualMachine.pendingException == null && !virtualMachine.context.hasPendingException()) {
            stack[sp - 2] = bigIntArithmetic(virtualMachine, opcode, left, right);
            frame.sp = sp - 1;
            frame.advance(opcode);
            return;
        }
        frame.beginStackOpcode();
        JSValue right = virtualMachine.valueStack.pop();
        JSValue left = virtualMachine.valueStack.pop();
        VirtualMachine.NumericPair pair = virtualMachine.numericPair(left, right);
        JSValue result = JSUndefined.INSTANCE;
        if (pair != null) {
            if (pair.bigInt()) {
                result = bigIntArithmetic(virtualMachine, opcode, (JSBigInt) pair.left(), (JSBigInt) pair.right());
            } else {
                double x = ((JSNumber) pair.left()).value();
                double y = ((JSNumber) pair.right()).value();
                result = JSNumber.of(switch (opcode) {
                    case MUL -> x * y;
                    case SUB -> x - y;
                    case DIV -> x / y;
                    case MOD -> x % y;
                    case POW -> ExponentialFunctions.pow(x, y);
                    default -> throw new IllegalArgumentException("Unexpected arithmetic opcode " + opcode);
                });
            }
        }
        virtualMachine.valueStack.push(result);
        frame.finishStackOpcode(opcode);
    }

    private static void postIncrement(Opcode opcode, StackFrame frame, int delta) {
        if (frame.peek(0) instanceof JSNumber number) {
            frame.push(JSNumber.of(number.value() + delta));
            frame.advance(opcode);
            return;
        }
        CallStack operandStack = frame.beginStackOpcode();
        JSValue operand = operandStack.pop();
        JSValue oldValue = frame.virtualMachine.toNumericValue(operand);
        operandStack.push(oldValue);
        operandStack.push(frame.virtualMachine.incrementNumericValue(oldValue, delta));
        frame.finishStackOpcode(opcode);
    }

    public static JSNumber remainder(double x, double y) {
        // Positive integer operands give the same remainder under integer and floating-point division.
        // All zero and negative dividends use floating point to preserve the sign of zero.
        int dividend = (int) x;
        int divisor = (int) y;
        if (dividend > 0 && divisor > 0 && x == dividend && y == divisor) {
            return JSNumber.of(dividend % divisor);
        }
        return JSNumber.of(x % y);
    }

    private static void shiftSigned(Opcode opcode, StackFrame frame, boolean leftShift) {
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
        frame.advance(opcode);
    }

    private static JSNumber unsignedShift(JSNumber left, JSNumber right) {
        return JSNumber.of(Integer
                .toUnsignedLong(JSTypeConversions.toInt32(left.value()) >>> JSTypeConversions.toInt32(right.value())));
    }

    private static JSValue unsignedShiftOperand(VirtualMachine virtualMachine, JSValue value) {
        JSValue primitive;
        try {
            primitive = JSTypeConversions.toPrimitive(virtualMachine.context, value,
                    JSTypeConversions.PreferredType.NUMBER);
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            return null;
        } catch (JSException e) {
            virtualMachine.pendingException = e.getErrorValue() != null
                    ? e.getErrorValue()
                    : virtualMachine.context.throwError(e.getMessage() != null ? e.getMessage() : "toPrimitive");
            return null;
        }
        if (primitive == null || virtualMachine.pendingException != null || primitive instanceof JSBigInt) {
            return primitive;
        }
        JSValue number = JSTypeConversions.toNumber(virtualMachine.context, primitive);
        virtualMachine.capturePendingException();
        return number;
    }
}
