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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.List;

final class TaggedTemplateExpressionCompiler {
    private TaggedTemplateExpressionCompiler() {
    }

    static void compile(CompilerContext compilerContext, TaggedTemplateExpression taggedTemplate) {
        BytecodeEmitter emitter = compilerContext.emitter;
        boolean isTailCall = compilerContext.emitTailCalls;
        compilerContext.emitTailCalls = false;

        // Tagged template: tag`template`
        // The tag function receives:
        // 1. A template object (array-like) with cooked strings and a 'raw' property
        // 2. The values of the substitutions as additional arguments

        String callee = CallPrinter.print(taggedTemplate.getTag());
        TemplateLiteral template = taggedTemplate.getQuasi();
        List<Expression> expressions = template.getExpressions();

        // Check if this is a method call (tag is a member expression)
        if (taggedTemplate.getTag() instanceof MemberExpression memberExpression) {
            // For method calls: obj.method`template`
            // We need to preserve obj as the 'this' value: Stack: -> receiver function
            InvocationCompiler.emitMemberCalleeWithReceiver(compilerContext, memberExpression, false, null, callee);

            // SWAP converts obj/func to func/obj for CallOpcodes.call and locks property chain
            emitter.emitOpcode(Opcode.SWAP);
        } else if (taggedTemplate.getTag() instanceof Identifier tag
                && WithBindingCompiler.hasNearerObject(compilerContext, tag.getName())) {
            // Inside `with`, the receiver is the with object the name resolved on.
            WithBindingCompiler.CALL.emitLookup(compilerContext, tag.getName());
        } else {
            // Regular function call: func`template`
            // Compile the tag function first (will be the callee)
            compilerContext.compileExpression(taggedTemplate.getTag());

            // Add undefined as receiver/thisArg
            emitter.emitOpcode(Opcode.UNDEFINED);
        }

        // QuickJS behavior: each call site uses a stable, frozen template object.
        // Build it once in the constant pool and pass it as the first argument.
        emitter.emitPushConstant(createTaggedTemplateObject(compilerContext, template));

        // Add substitution expressions as additional arguments
        for (Expression expression : expressions) {
            compilerContext.compileExpression(expression);
        }

        // Call the tag function
        // argCount = 1 (template array) + number of expressions
        int argCount = 1 + expressions.size();
        emitter.emitSourcePosition(taggedTemplate.getLocation());
        compilerContext.callSiteNames.nameCall(taggedTemplate, callee, CallSites.Kind.CALL);
        boolean isMethodCall = taggedTemplate.getTag() instanceof MemberExpression;
        if (isMethodCall) {
            emitter.emitOpcodeU16(isTailCall ? Opcode.TAIL_CALL_METHOD : Opcode.CALL_METHOD, argCount);
        } else {
            emitter.emitOpcodeU16(isTailCall ? Opcode.TAIL_CALL : Opcode.CALL, argCount);
        }
    }

    private static JSArray createTaggedTemplateObject(CompilerContext compilerContext, TemplateLiteral template) {
        List<String> cookedQuasis = template.getQuasis();
        List<String> rawQuasis = template.getRawQuasis();
        int segmentCount = rawQuasis.size();

        JSContext realm = compilerContext.requireRealm("A tagged template's strings array", template);
        JSArray templateObject = new JSArray(realm);
        JSArray rawArray = new JSArray(realm);

        for (int i = 0; i < segmentCount; i++) {
            JSString rawValue = new JSString(rawQuasis.get(i));
            rawArray.set(i, rawValue);
            rawArray.defineProperty(JSPropertyKey.fromIndex(i),
                    JSPropertyDescriptor.dataDescriptor(rawValue, JSPropertyDescriptor.DataState.Enumerable));

            String cookedQuasi = cookedQuasis.get(i);
            JSValue cookedValue = cookedQuasi == null ? JSUndefined.INSTANCE : new JSString(cookedQuasi);
            templateObject.set(i, cookedValue);
            templateObject.defineProperty(JSPropertyKey.fromIndex(i),
                    JSPropertyDescriptor.dataDescriptor(cookedValue, JSPropertyDescriptor.DataState.Enumerable));
        }

        // QuickJS/spec attributes for template objects.
        rawArray.defineProperty(JSPropertyKey.LENGTH, JSNumber.of(segmentCount), JSPropertyDescriptor.DataState.None);
        templateObject.defineProperty(JSPropertyKey.LENGTH, JSNumber.of(segmentCount),
                JSPropertyDescriptor.DataState.None);
        templateObject.defineProperty(JSPropertyKey.fromString("raw"), rawArray, JSPropertyDescriptor.DataState.None);

        rawArray.freeze();
        templateObject.freeze();
        return templateObject;
    }
}
