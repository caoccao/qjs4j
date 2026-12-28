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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.loop.CallLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Link an already decoded expression to an optional unboxed implementation. A reference describes a load, never its
 * value. Receiver feedback is only a hint. Each plan checks the live function and its effects before running.
 * Unrecognized calls and failed guards use {@link CallLoop} with the ordinary calling convention.
 */
final class NumericCallLinker {
    private final ArrayList<Invocation> calls = new ArrayList<>();
    private boolean conditional;
    private boolean dropped;
    private final Load[] loads;
    private final int locals;
    private boolean present;

    NumericCallLinker(int size, int locals) {
        this.locals = locals;
        loads = new Load[size];
    }

    boolean condition(int register, boolean present) {
        if (conditional || calls.isEmpty() || calls.get(calls.size() - 1).output != register) {
            return false;
        }
        conditional = true;
        this.present = present;
        return true;
    }

    boolean drop(int register) {
        if (calls.size() != 1 || calls.get(0).output != register || conditional) {
            return false;
        }
        dropped = true;
        return true;
    }

    boolean isReference(int register) {
        return register >= 0 && loads[register] != null;
    }

    NumericLoop link(Body body) {
        if (calls.isEmpty()) {
            return null;
        }
        // A bound callback may depend on its receiver. These locals can change on every iteration.
        for (Invocation call : calls) {
            if (call.atom >= 0 && call.source >= 0
                    && (call.source == body.header.counter() || call.source == body.destination)) {
                return null;
            }
        }
        Invocation first = calls.get(0);
        if (body.read != null && !dropped && calls.size() == 1) {
            return linkIndexed(body, first);
        }
        if (dropped || conditional) {
            return linkEffects(body, first);
        }
        if (body.destination < 0) {
            return null;
        }
        if (calls.size() > 1 || isReference(first.source)) {
            return linkNumbers(body);
        }
        if (first.source >= locals) {
            return null;
        }
        if (first.atom < 0 || first.args.length > 0 && isReference(first.args[0]) || first.args.length > 1) {
            return linkDirect(body, first, null);
        }
        var header = body.header;
        if (first.args.length == 0 && body.saw(first, JSObject.class)) {
            // The private name occupies one more slot than the call operands.
            return new NumericLoop.PrivateUpdate(header.counter(), header.limit(), header.comparison(),
                    header.increment(), body.destination, body.result, Math.max(first.base + 3, body.space),
                    body.cost - 1, body.inputs(), body.initial, body.operations, first.method(), linkNumbers(body));
        }
        return linkNumbers(body);
    }

    private NumericLoop linkDirect(Body body, Invocation call, NumericLoop alternate) {
        int start = call.atom >= 0 && call.args.length > 0 && isReference(call.args[0]) ? 1 : 0;
        int count = call.args.length - start;
        if (count < 1 || count > 2 || !number(body, call.args[start])
                || count == 2 && !number(body, call.args[start + 1])) {
            return null;
        }
        var header = body.header;
        var target = new NumericLoop.Call(call.position, call.base, call.source, call.atom, call.args[start],
                count == 2 ? call.args[start + 1] : -1, call.output);
        if (start == 0) {
            return new NumericLoop.DirectCall(header.counter(), header.limit(), header.comparison(), header.increment(),
                    body.destination, body.result, body.space, body.cost - 1, body.inputs(), body.initial,
                    body.operations, target, alternate);
        }
        Load self = loads[call.args[0]];
        JSValue literal = switch (self.opcode) {
            case NULL -> JSNull.INSTANCE;
            case UNDEFINED -> JSUndefined.INSTANCE;
            default -> null;
        };
        if (literal == null && self.opcode != Opcode.GET_VAR) {
            return null;
        }
        var forward = new NumericLoop.Forward(call.atom, literal, self.atom, call.cost);
        return new NumericLoop.ForwardedCall(header.counter(), header.limit(), header.comparison(), header.increment(),
                body.destination, body.result, body.space, body.cost, body.inputs(), body.initial, body.operations,
                target, forward);
    }

    private NumericLoop linkEffects(Body body, Invocation first) {
        if (first.source >= locals || first.atom < 0 || body.read != null || !numbers(body, first)) {
            return null;
        }
        NumericLoop.Method write = null;
        if (dropped) {
            if (first.base != 0 || first.args.length < 1 || first.args.length > 2) {
                return null;
            }
            write = first.method();
        }
        if (body.destination < 0) {
            if (write == null || calls.size() != 1) {
                return null;
            }
            if (first.args.length == 1 && body.guard == null && body.saw(first, JSObject.class)) {
                var header = body.header;
                return new NumericLoop.FieldUpdate(header.counter(), header.limit(), header.comparison(),
                        header.increment(), body.space, body.inputs(), body.initial, body.operations, write);
            }
            return new NumericLoop.MethodCalls(body, write, null, false, false);
        }
        if (calls.size() != (dropped ? 2 : 1)) {
            return null;
        }
        Invocation last = calls.get(calls.size() - 1);
        if (last.source != first.source || last.atom < 0 || last.args.length > 1 || conditional && last.args.length == 0
                || !numbers(body, last)) {
            return null;
        }
        return new NumericLoop.MethodCalls(body, write, last.method(), conditional, present);
    }

    private NumericLoop linkIndexed(Body body, Invocation call) {
        var header = body.header;
        var read = body.read;
        if (read.atom() >= 0 || call.atom < 0 || call.position != read.position()) {
            return null;
        }
        if (!conditional && call.source == read.output() && call.args.length == 0) {
            var element = new NumericLoop.IndexedRead(read.position(), read.source(), read.index(), call.output, -1, -1,
                    read.targets());
            return new NumericLoop.IndexedMethod(header.counter(), header.limit(), header.comparison(),
                    header.increment(), body.destination, body.result, body.space, body.cost - 1, body.inputs(),
                    body.initial, body.operations, element, call.atom);
        }
        if (call.source < locals && call.args.length == 1 && call.args[0] == read.output()) {
            return new NumericLoop.MethodCalls(body, null, call.method(), conditional, present);
        }
        return null;
    }

    private NumericLoop linkNumbers(Body body) {
        if (body.read != null) {
            return null;
        }
        var targets = new NumericLoop.NumberCall[calls.size()];
        for (int i = 0; i < targets.length; i++) {
            Invocation call = calls.get(i);
            int global = -1;
            if (isReference(call.source)) {
                if (loads[call.source].opcode != Opcode.GET_VAR) {
                    return null;
                }
                global = loads[call.source].atom;
            } else if (call.source >= locals) {
                return null;
            }
            if (call.atom < 0 || call.args.length > 1 || !numbers(body, call)) {
                return null;
            }
            int input = call.args.length == 0 ? call.output : call.args[0];
            targets[i] = new NumericLoop.NumberCall(call.position, global, call.source, call.atom, input, call.output,
                    call.cost);
        }
        var header = body.header;
        // A unary method can bind a numeric operator, a user-defined function or a keyed read.
        Invocation first = calls.get(0);
        NumericLoop alternate = calls.size() == 1 && first.source < locals && first.args.length == 1
                ? linkDirect(body, first, new NumericLoop.MethodCalls(body, null, first.method(), false, false))
                : null;
        return new NumericLoop.NumberCalls(header.counter(), header.limit(), header.comparison(), header.increment(),
                body.destination, body.result, body.space, body.cost, body.inputs(), body.initial, body.operations,
                targets, alternate);
    }

    void load(int slot, Opcode opcode, int atom, int receiver) {
        loads[slot] = new Load(opcode, atom, receiver);
    }

    private boolean number(Body body, int slot) {
        if (slot < 0 || isReference(slot)) {
            return false;
        }
        if (slot < locals) {
            body.required.set(slot);
        }
        return true;
    }

    private boolean numbers(Body body, Invocation call) {
        for (int slot : call.args) {
            if (!number(body, slot)) {
                return false;
            }
        }
        return true;
    }

    boolean record(int[] stack, int base, int top, int position, int output, int cost) {
        int target = stack[base];
        int receiver = stack[base + 1];
        Load method = isReference(target) ? loads[target] : null;
        boolean named = method != null && method.opcode == Opcode.GET_FIELD2;
        // Only a matching method/receiver pair or a plain call with undefined this can elide the receiver load.
        if (named
                ? method.receiver != receiver
                : !isReference(receiver) || loads[receiver].opcode != Opcode.UNDEFINED) {
            return false;
        }
        int source = named ? receiver : target;
        int atom = named ? method.atom : -1;
        calls.add(new Invocation(position, base, source, atom, Arrays.copyOfRange(stack, base + 2, top), output, cost));
        return true;
    }

    record Body(NumericLoopDecoder.Header header, FunctionCaches caches, int destination, NumericLoop.Result result,
            int space, int cost, BitSet required, double[] initial, NumericLoop.Binary[] operations,
            NumericLoop.IndexedRead read, NumericLoop.Guard guard) {
        int[] inputs() {
            return required.stream().toArray();
        }

        boolean saw(Invocation call, Class<? extends JSValue> type) {
            JSPropertyCache field = caches.findFieldReadCache(call.atom);
            return field != null && field.hasReceiverType(type);
        }
    }

    private record Invocation(int position, int base, int source, int atom, int[] args, int output, int cost) {
        NumericLoop.Method method() {
            return new NumericLoop.Method(position, source, atom, args.length > 0 ? args[0] : -1,
                    args.length > 1 ? args[1] : -1, output, cost);
        }
    }

    private record Load(Opcode opcode, int atom, int receiver) {
    }
}
