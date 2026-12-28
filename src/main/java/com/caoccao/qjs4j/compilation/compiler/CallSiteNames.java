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
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.utils.DtoaConverter;
import com.caoccao.qjs4j.vm.bytecode.CallSites;

import java.util.function.BooleanSupplier;

/**
 * Names what the instructions of a function call or iterate, for the errors when that fails, with the names that V8
 * finds by the positions of the instructions. An error in an iterable is reported as one of the iteration when both are
 * at the same position, for instance that of the call in {@code [...f()]}.
 */
final class CallSiteNames {
    /** The body of the function being compiled, or null for other code. */
    private BlockStatement body;
    private final BytecodeEmitter emitter;
    /** The innermost iteration whose iterable is being compiled, or null. */
    private Iteration iteration;
    /**
     * Where the statement being compiled starts, or what V8 takes for one: the initializer of a declaration, what a
     * loop iterates, and each operand of a comma but the first.
     */
    private int statementPosition;

    CallSiteNames(BytecodeEmitter emitter) {
        this.emitter = emitter;
    }

    /**
     * Compile what {@code yield*} delegates to, and find the site of the iteration. While the position of the statement
     * is in effect, V8 finds what is there: an iteration around the {@code yield*}, or a call of its value.
     */
    CallSite compileDelegation(CompilerContext compilerContext, YieldExpression expression, Role role) {
        FollowingParts.Place place = FollowingParts.describe(body, expression, role == Role.ASYNC_DELEGATION,
                statementPosition);
        compileIterable(compilerContext, expression.getArgument(), role, place.text());
        if (!place.reached()) {
            return null;
        }
        if (ExpressionPositions.last(expression.getArgument(), place.first()) != null) {
            return describeIteration(expression.getArgument(), role, place.first(), place.text());
        }
        CallSite site = find(statementPosition);
        for (int i = place.calls().size() - 1; i >= 0 && site == null; i--) {
            InvocationExpression call = place.calls().get(i);
            if (call.getLocation().offset() == statementPosition) {
                site = callSite(call);
            }
        }
        return site;
    }

    /** Compile what an iteration takes its elements from. */
    void compileIterable(CompilerContext compilerContext, Expression iterable, Role role) {
        compileIterable(compilerContext, iterable, role, "");
    }

    private void compileIterable(CompilerContext compilerContext, Expression iterable, Role role, String following) {
        Iteration outer = iteration;
        iteration = new Iteration(iterable, ExpressionPositions.of(iterable), role, following, outer);
        compilerContext.compileExpression(iterable);
        iteration = outer;
    }

    /** The site of the array pattern that an assignment has on its left. */
    CallSite describeAssignedArray(CompilerContext compilerContext, AssignmentExpression assignment) {
        CallSite site = find(assignment.getLocation().offset());
        return site == null ? describeRepeatedRead(compilerContext, assignment.getRight()) : site;
    }

    /**
     * The site of the array pattern in a declaration. V8 has the iteration start where the initializer starts, which is
     * only the position of the initializer itself when it is, for example, a variable or a call of one.
     */
    CallSite describeDeclaredArray(CompilerContext compilerContext, VariableDeclarator declarator) {
        Expression value = declarator.getInitializer();
        int start = declarator.getInitializerLocation().offset();
        if (ExpressionPositions.of(value) == start) {
            return CallPrinter.printIterable(value, start, false);
        }
        Expression call = ExpressionPositions.callAtStart(value, start);
        return call == null ? describeRepeatedRead(compilerContext, value) : callSite(call);
    }

    /**
     * The site of an iteration that starts right after its iterable has been computed.
     *
     * @param iterable
     *            the iterable
     * @param role
     *            the kind of iteration
     * @param first
     *            whether the iterable is the first to be evaluated in its statement
     * @return the site, or null when V8 finds no expression and describes the value
     */
    CallSite describeIteration(Expression iterable, Role role, boolean first) {
        return describeIteration(iterable, role, first, "");
    }

    private CallSite describeIteration(Expression iterable, Role role, boolean first, String following) {
        Expression last = ExpressionPositions.last(iterable, first);
        int position = ExpressionPositions.of(iterable);
        if (last == null ? role == Role.LOOP || role == Role.ASYNC_LOOP : last.getLocation().offset() == position) {
            return describe(iterable, position, role, following);
        }
        return last == null ? null : describeLast(iterable, last);
    }

    /**
     * The site of the instructions that look up the variable of a call. V8 gives them no position of their own, so that
     * of the statement is in effect, which is the one of the call when the statement starts with it.
     *
     * @return the site, or null when V8 finds no expression
     */
    CallSite describeLookup(CallExpression call, String callee) {
        int position = call.getLocation().offset();
        CallSite site = find(position);
        return site == null && position == statementPosition ? new CallSite(callee, CallSites.Kind.CALL) : site;
    }

    /** The site of the instructions that look up a variable whose value is iterated, or null. */
    CallSite describeLookup(Identifier variable) {
        return iteration == null ? null : find(variable.getLocation().offset());
    }

    /** The outermost iteration whose iterable is at a position. V8 searches the function from the outside. */
    private CallSite find(int position) {
        Iteration found = null;
        for (Iteration candidate = iteration; candidate != null; candidate = candidate.outer) {
            if (candidate.position == position) {
                found = candidate;
            }
        }
        return found == null ? null : describe(found.iterable, position, found.role, found.following);
    }

    /** Name the instruction that is emitted next and awaits a value, which can read its {@code then}. */
    void nameAwait(AwaitExpression expression) {
        Expression last = ExpressionPositions.last(expression.getArgument(),
                expression.getLocation().offset() == statementPosition);
        CallSite site = find((last == null ? expression : last).getLocation().offset());
        emitter.emitCallSite(site != null || last == null ? site : describeLast(expression.getArgument(), last));
    }

    /**
     * Name the call that is emitted next.
     *
     * @param call
     *            the call, {@code new} or tagged template
     * @param callee
     *            the callee's name
     * @param kind
     *            how the instruction calls it
     */
    void nameCall(Expression call, String callee, CallSites.Kind kind) {
        CallSite site = iteration == null ? null : find(call.getLocation().offset());
        if (site != null) {
            emitter.emitCallSite(site);
        } else {
            emitter.emitCallSite(callee, kind);
        }
    }

    /**
     * Name the instruction that is emitted next and can call a getter, a conversion or a proxy's trap.
     *
     * @param expression
     *            the expression that the instruction computes
     */
    void nameOperation(Expression expression) {
        if (iteration != null) {
            emitter.emitCallSite(find(expression.getLocation().offset()));
        }
    }

    /**
     * Name the instruction that is emitted next and reads a property for an object pattern.
     *
     * @param property
     *            the property
     * @param source
     *            what the pattern takes apart, or null
     */
    void namePatternRead(ObjectProperty<?> property, PatternSource source) {
        if (source != null && !source.nested() && isReadFirst(property)
                && (!property.isComputed() || property.getKey() instanceof Literal)) {
            emitter.emitCallSite(source.name(), CallSites.Kind.PATTERN);
        }
    }

    /** Name the instruction that is emitted next and copies the properties that an object pattern has not read. */
    void namePatternRest(PatternSource source) {
        if (source != null && !source.nested()) {
            emitter.emitCallSite(source.name(), CallSites.Kind.PATTERN);
        }
    }

    /**
     * Name the instruction that is emitted next and reads the function for a method call. V8 has the call at the same
     * position as the property when the name of the property comes right before the arguments.
     *
     * @param member
     *            the property
     * @param call
     *            the call, or null
     * @param callee
     *            the callee's name
     */
    void nameRead(MemberExpression member, Expression call, String callee) {
        if (call != null && call.getLocation().offset() == member.getLocation().offset()) {
            nameCall(call, callee, CallSites.Kind.CALL);
        } else {
            nameOperation(member);
        }
    }

    /**
     * Name the element that a spread takes the arguments of a call from, for the instruction that is emitted next.
     *
     * @param argument
     *            the spread argument
     * @param last
     *            whether it is the only spread and the last argument. V8 passes that to the call as it is, and makes an
     *            array of the arguments otherwise.
     */
    void nameSpreadArgument(Expression argument, boolean last) {
        if (last) {
            emitter.emitCallSite(CallPrinter.print(argument), CallSites.Kind.ARGUMENTS);
            return;
        }
        Expression call = ExpressionPositions.callAt(argument);
        emitter.emitCallSite(call == null ? null : callSite(call));
    }

    /**
     * Name the instruction that is emitted next and reads the property of an update or a compound assignment. V8 gives
     * it no position, so what the property's object or key called last is found.
     */
    void nameUpdatedRead(MemberExpression member) {
        CallSite site = member.isComputed() && ExpressionPositions.last(member.getProperty(), false) != null
                ? describeLeftover(member.getProperty())
                : describeLeftover(member.getObject());
        emitter.emitCallSite(site);
    }

    void setBody(BlockStatement body) {
        this.body = body;
    }

    /** Take an expression for a statement. One with commas starts at its first operand. */
    void setStatementPosition(Expression expression) {
        while (expression instanceof SequenceExpression sequence) {
            expression = sequence.getExpressions().get(0);
        }
        statementPosition = ExpressionPositions.of(expression);
    }

    void setStatementPosition(SourceLocation location) {
        statementPosition = location.offset();
    }

    /** Name what a pattern, which is about to be compiled, takes apart when its target got its default value. */
    void useDefaultValue(CompilerContext compilerContext, Pattern pattern, Expression value) {
        if (pattern instanceof ArrayPattern || pattern instanceof ArrayExpression) {
            compilerContext.arrayPatternSite = describeIteration(value, Role.ITERATION, false);
        } else if (pattern instanceof ObjectPattern || pattern instanceof ObjectExpression) {
            compilerContext.objectPatternSource = new PatternSource(CallPrinter.print(value), null, false);
        }
    }

    private static CallSite callSite(Expression call) {
        return new CallSite(
                call instanceof TaggedTemplateExpression tagged
                        ? CallPrinter.print(tagged.getTag())
                        : CallPrinter.print(((InvocationExpression) call).getCallee(),
                                call instanceof CallExpression link && link.continuesOptionalChain()),
                CallSites.Kind.CALL);
    }

    private static CallSite describe(Expression iterable, int position, Role role, String following) {
        if (role == Role.DELEGATION || role == Role.ASYNC_DELEGATION) {
            return new CallSite("yield* " + CallPrinter.INTERMEDIATE_VALUE + following,
                    role == Role.DELEGATION ? CallSites.Kind.ITERATION : CallSites.Kind.ASYNC_ITERATION);
        }
        return CallPrinter.printIterable(iterable, position, role == Role.ASYNC_LOOP);
    }

    /** The site of an instruction without a position of its own after an expression whose value it takes, or null. */
    private static CallSite describeLast(Expression expression, Expression last) {
        if (expression instanceof AssignmentExpression assignment && last instanceof ObjectExpression) {
            return new CallSite(CallPrinter.print(assignment.getRight()), CallSites.Kind.CALL);
        }
        return ExpressionPositions.isCall(last) ? callSite(last) : null;
    }

    /**
     * The site of the array pattern of a parameter or a catch clause, whose iteration starts at the position that the
     * code before it has left.
     *
     * @param before
     *            the expression evaluated before it, or null
     */
    static CallSite describeLeftover(Expression before) {
        Expression last = before == null ? null : ExpressionPositions.last(before, false);
        return last == null ? null : describeLast(before, last);
    }

    /**
     * The message of an object pattern whose value is null or undefined.
     *
     * @param first
     *            the first property, or null when the pattern has none, or only a rest
     * @param source
     *            what the pattern takes apart, or null
     */
    static CallSite describePattern(ObjectProperty<?> first, PatternSource source) {
        // The check of the value has no name to report when V8 leaves it to the first read.
        String name = first == null || first.isComputed()
                ? null
                : first.getKey() instanceof Literal literal && literal.getValue() instanceof Number number
                        ? DtoaConverter.convert(number.doubleValue())
                        : keyName(first);
        boolean named = source != null && (name == null || !source.nested() && isReadFirst(first));
        return new CallSite(
                CallPrinter.describeNotDestructurable(name, named ? source.name() : null, named ? source.key() : null),
                CallSites.Kind.PATTERN);
    }

    /**
     * The site of a value like {@code (o, o)}, which reads the same variable twice. V8 has nothing to do for the second
     * read when the variable is in a context, so the instruction after it gets its position, which is the one of the
     * comma.
     *
     * @return the site, or null for another value
     */
    private static CallSite describeRepeatedRead(CompilerContext compilerContext, Expression value) {
        Expression expression = value;
        while (expression instanceof SequenceExpression sequence && sequence.getExpressions().size() == 2) {
            Expression first = sequence.getExpressions().get(0);
            expression = sequence.getExpressions().get(1);
            if (first instanceof Identifier variable && expression instanceof Identifier repeated
                    && variable.getName().equals(repeated.getName())) {
                BooleanSupplier shared = shared(compilerContext, variable);
                CallSite site = shared == null
                        ? null
                        : CallPrinter.printIterable(value, ExpressionPositions.of(value), false);
                return site == null ? null : new CallSite(site.name(), site.kind(), shared);
            }
        }
        return null;
    }

    /**
     * Whether an object pattern reads a property right after it has got to its target, which is at the same position.
     */
    private static boolean isReadFirst(ObjectProperty<?> property) {
        Pattern target = property.getValue();
        if (target instanceof AssignmentPattern || target instanceof AssignmentExpression) {
            return false;
        }
        return !(target instanceof MemberExpression member)
                || ExpressionPositions.last(member.getObject(), false) == null
                        && (!member.isComputed() || ExpressionPositions.last(member.getProperty(), false) == null);
    }

    private static String keyName(ObjectProperty<?> property) {
        return property.isComputed()
                ? null
                : property.getKey() instanceof Identifier identifier
                        ? identifier.getName()
                        : property.getKey() instanceof Literal literal && literal.getValue() instanceof String name
                                ? name
                                : null;
    }

    /**
     * Whether V8 has a variable in a context, once the function has been compiled; null when it never has. The other
     * variables of a script's top level are in one as well, but V8 does read them again.
     */
    private static BooleanSupplier shared(CompilerContext compilerContext, Identifier variable) {
        String name = variable.getName();
        if (JSKeyword.THIS.equals(name) || JSKeyword.ARGUMENTS.equals(name)
                || WithBindingCompiler.hasNearerObject(compilerContext, name) || compilerContext.mayContainDirectEval) {
            return null;
        }
        Integer local = compilerContext.scopeManager.findLocalInScopes(name);
        if (local != null) {
            return () -> compilerContext.captureResolver.isLocalShared(local, name);
        }
        return compilerContext.captureResolver.resolveCapturedBindingIndex(name) != null
                || compilerContext.scriptConstants.contains(name) ? () -> true : null;
    }

    /**
     * Name what a pattern that is about to be compiled takes apart: the value of a property.
     *
     * @param compilerContext
     *            the context of the pattern
     * @param pattern
     *            the pattern
     * @param source
     *            what the pattern around it takes apart, or null
     * @param property
     *            the property
     */
    static void useProperty(CompilerContext compilerContext, Pattern pattern, PatternSource source,
            ObjectProperty<?> property) {
        if (source == null || source.nested()) {
            return;
        }
        if (pattern instanceof ArrayPattern || pattern instanceof ArrayExpression) {
            compilerContext.arrayPatternSite = new CallSite(source.name(), CallSites.Kind.PATTERN);
        } else if (pattern instanceof ObjectPattern || pattern instanceof ObjectExpression) {
            compilerContext.objectPatternSource = new PatternSource(source.name(), keyName(property), true);
        }
    }

    /** An iteration around the code that is being compiled. */
    private record Iteration(Expression iterable, int position, Role role, String following, Iteration outer) {
    }

    /**
     * What an object pattern takes apart.
     *
     * @param name
     *            its name
     * @param key
     *            the property that gives a nested pattern its value; null when it has no name, and for other patterns
     * @param nested
     *            whether the pattern is nested. V8 names the source then only while it checks the value.
     */
    record PatternSource(String name, String key, boolean nested) {
    }

    /** What an iteration does, which decides how V8 names its iterable. */
    enum Role {
        ASYNC_DELEGATION,
        ASYNC_LOOP,
        DELEGATION,
        /** An array literal's spread or an array pattern. */
        ITERATION,
        LOOP
    }
}
