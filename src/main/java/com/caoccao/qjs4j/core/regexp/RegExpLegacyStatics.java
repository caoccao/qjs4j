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

package com.caoccao.qjs4j.core.regexp;

import com.caoccao.qjs4j.core.JSContext;

/**
 * One realm's RegExp legacy static state: {@code RegExp.input}, {@code RegExp.lastMatch}, {@code RegExp.lastParen},
 * {@code RegExp.leftContext}, {@code RegExp.rightContext} and {@code RegExp.$1} through {@code RegExp.$9}.
 * <p>
 * A plain state holder with no reference back to the context: nothing here needs the realm, and every write goes
 * through {@link #update} after a successful match. {@link JSContext} keeps the public accessors and delegates to this
 * class, so {@code RegExpConstructor} and {@code RegExpPrototype} are unaffected.
 */
public final class RegExpLegacyStatics {
    /** The number of captures with a name: {@code RegExp.$1} through {@code RegExp.$9}. */
    private static final int ADDRESSABLE_CAPTURES = 9;
    private String input;
    /**
     * {@code RegExp.leftContext}, built on first read; null until then.
     */
    private String leftContext;
    /** The start and the end of the last match in {@link #matchSubject}, then those of each of its captures. */
    private int[] offsets;
    /**
     * {@code RegExp.rightContext}, built on first read; null until then.
     */
    private String rightContext;
    /**
     * The subject of the last successful match. Kept apart from {@link #input}, which a script can reassign without
     * changing the values that come from the match.
     */
    private String subject;

    public RegExpLegacyStatics() {
        update("", new int[]{0, 0});
    }

    private String capture(int index) {
        // A group that took no part in the match has no offsets, and a closed context has no subject.
        return offsets[index * 2] < 0 || subject == null
                ? ""
                : subject.substring(offsets[index * 2], offsets[index * 2 + 1]);
    }

    /**
     * The value of {@code RegExp.$n}.
     *
     * @param captureIndex
     *            the one-based capture index
     * @return the capture, or the empty string when there is none
     */
    public String getCapture(int captureIndex) {
        return captureIndex < 1 || captureIndex > ADDRESSABLE_CAPTURES || captureIndex >= offsets.length / 2
                ? ""
                : capture(captureIndex);
    }

    public String getInput() {
        return input;
    }

    /**
     * The value of {@code RegExp.lastMatch}.
     *
     * @return the text of the last match, or null after {@link #release()}
     */
    public String getLastMatch() {
        return subject == null ? null : capture(0);
    }

    /**
     * The value of {@code RegExp.lastParen}: the last capture group by position, whether or not it took part in the
     * match. {@code /(a)|(z)/.exec('a')} gives the empty string, as in V8. QuickJS has no legacy statics, so V8 is the
     * reference here.
     *
     * @return the capture, or null after {@link #release()}
     */
    public String getLastParen() {
        if (subject == null) {
            return null;
        }
        return offsets.length > 2 ? capture(offsets.length / 2 - 1) : "";
    }

    /**
     * The value of {@code RegExp.leftContext}: the last match's subject before the match.
     *
     * @return the left context, or null after {@link #release()}
     */
    public String getLeftContext() {
        if (leftContext == null && subject != null) {
            leftContext = subject.substring(0, offsets[0]);
        }
        return leftContext;
    }

    /**
     * The value of {@code RegExp.rightContext}: the last match's subject after the match.
     *
     * @return the right context, or null after {@link #release()}
     */
    public String getRightContext() {
        if (rightContext == null && subject != null) {
            rightContext = subject.substring(offsets[1]);
        }
        return rightContext;
    }

    /**
     * Drop everything this holds.
     * <p>
     * Called from {@link JSContext#close()}: the last subject string can be arbitrarily large, and a closed context
     * must own nothing.
     */
    public void release() {
        input = null;
        subject = null;
        leftContext = null;
        rightContext = null;
    }

    public void setInput(String inputValue) {
        if (inputValue == null) {
            input = "";
        } else {
            input = inputValue;
        }
    }

    /**
     * Record a successful match. The strings are built when a script reads them, which it hardly ever does. Copying the
     * text around each match would also make a global replace, split or exec loop quadratic in the subject length.
     *
     * @param subject
     *            the subject string
     * @param offsets
     *            the start and the end of the match and then of each capture, with a negative start for a group that
     *            took no part; the caller must not change the array afterwards
     */
    public void update(String subject, int[] offsets) {
        this.input = subject;
        this.subject = subject;
        this.offsets = offsets;
        this.leftContext = null;
        this.rightContext = null;
    }
}
