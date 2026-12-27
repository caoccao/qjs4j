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
    /** The last successful match, or null after {@link #release()}. */
    private Match match;

    public RegExpLegacyStatics() {
        update("", new int[]{0, 0});
    }

    /**
     * The value of {@code RegExp.$n}.
     *
     * @param captureIndex
     *            the one-based capture index
     * @return the capture, or the empty string when there is none
     */
    public String getCapture(int captureIndex) {
        return match == null || captureIndex < 1 || captureIndex > ADDRESSABLE_CAPTURES
                || captureIndex >= match.offsets.length / 2 ? "" : match.capture(captureIndex);
    }

    public String getInput() {
        return match == null ? null : match.input;
    }

    /**
     * The value of {@code RegExp.lastMatch}.
     *
     * @return the text of the last match, or null after {@link #release()}
     */
    public String getLastMatch() {
        return match == null ? null : match.capture(0);
    }

    /**
     * The value of {@code RegExp.lastParen}: the last capture group by position, whether or not it took part in the
     * match. {@code /(a)|(z)/.exec('a')} gives the empty string, as in V8. QuickJS has no legacy statics, so V8 is the
     * reference here.
     *
     * @return the capture, or null after {@link #release()}
     */
    public String getLastParen() {
        if (match == null) {
            return null;
        }
        return match.offsets.length > 2 ? match.capture(match.offsets.length / 2 - 1) : "";
    }

    /**
     * The value of {@code RegExp.leftContext}: the last match's subject before the match.
     *
     * @return the left context, or null after {@link #release()}
     */
    public String getLeftContext() {
        if (match != null && match.leftContext == null) {
            match.leftContext = match.subject.substring(0, match.offsets[0]);
        }
        return match == null ? null : match.leftContext;
    }

    /** The last successful match, for a caller that has to {@linkplain #setMatch put it back}. */
    public Match getMatch() {
        return match;
    }

    /**
     * The value of {@code RegExp.rightContext}: the last match's subject after the match.
     *
     * @return the right context, or null after {@link #release()}
     */
    public String getRightContext() {
        if (match != null && match.rightContext == null) {
            match.rightContext = match.subject.substring(match.offsets[1]);
        }
        return match == null ? null : match.rightContext;
    }

    /**
     * Drop everything this holds.
     * <p>
     * Called from {@link JSContext#close()}: the last subject string can be arbitrarily large, and a closed context
     * must own nothing.
     */
    public void release() {
        match = null;
    }

    public void setInput(String inputValue) {
        if (match != null) {
            match.input = inputValue == null ? "" : inputValue;
        }
    }

    /** Take back the matches since another one. */
    public void setMatch(Match match) {
        this.match = match;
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
        match = new Match(subject, offsets);
    }

    /** A successful match. It is one object, so recording a match is a single store. */
    public static final class Match {
        /** {@code RegExp.input}, which a script can reassign without changing the values that come from the match. */
        private String input;
        /** {@code RegExp.leftContext}, built on first read; null until then. */
        private String leftContext;
        /** The start and the end of the match, then those of each of its captures. */
        private final int[] offsets;
        /** {@code RegExp.rightContext}, built on first read; null until then. */
        private String rightContext;
        private final String subject;

        private Match(String subject, int[] offsets) {
            this.input = subject;
            this.subject = subject;
            this.offsets = offsets;
        }

        private String capture(int index) {
            // A group that took no part in the match has no offsets.
            return offsets[index * 2] < 0 ? "" : subject.substring(offsets[index * 2], offsets[index * 2 + 1]);
        }
    }
}
