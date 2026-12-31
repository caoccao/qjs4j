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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.utils.unicode.segmentation.TextSegmenter;

import java.util.ArrayList;
import java.util.List;

/** Lazy segmentation with shared boundary caching and logarithmic containing lookups. */
public final class JSIntlSegments extends JSObject {
    private int cursor;
    private final JSIntlSegmenter segmenter;
    private final List<SegmentRange> segmentRanges = new ArrayList<>();
    private final String text;
    private final TextSegmenter textSegmenter;

    public JSIntlSegments(JSContext context, JSIntlSegmenter segmenter, String text) {
        super(context);
        this.segmenter = segmenter;
        this.text = text;
        textSegmenter = segmenter.createTextSegmenter(text);
    }

    public JSValue containing(JSContext context, JSValue indexValue) {
        double indexNumber = JSTypeConversions.toInteger(context, indexValue);
        if (context.hasPendingException() || indexNumber < 0 || indexNumber >= text.length()) {
            return JSUndefined.INSTANCE;
        }
        int index = (int) indexNumber;
        while (cursor <= index) {
            scanNext();
        }
        int low = 0;
        int high = segmentRanges.size() - 1;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (segmentRanges.get(middle).end() <= index) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return createSegmentDataObject(context, segmentRanges.get(low));
    }

    public JSIterator createIterator(JSContext context) {
        final int[] index = {0};
        return new JSIterator(context, () -> {
            if (index[0] == segmentRanges.size() && !scanNext()) {
                return JSIterator.IteratorResult.done(context);
            }
            return JSIterator.IteratorResult.of(context,
                    createSegmentDataObject(context, segmentRanges.get(index[0]++)));
        }, JSIterator.SEGMENT_ITERATOR);
    }

    private JSObject createSegmentDataObject(JSContext context, SegmentRange range) {
        JSObject result = context.createJSObject();
        result.createDataProperty(JSPropertyKey.fromString("segment"),
                new JSString(text.substring(range.start(), range.end())));
        result.createDataProperty(JSPropertyKey.INDEX, JSNumber.of(range.start()));
        result.createDataProperty(JSPropertyKey.INPUT, new JSString(text));
        if (segmenter.isWordGranularity()) {
            result.createDataProperty(JSPropertyKey.fromString("isWordLike"), JSBoolean.valueOf(range.wordLike()));
        }
        return result;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    private boolean scanNext() {
        context.checkExecutionInterrupt();
        int end = textSegmenter.next();
        if (end < 0) {
            return false;
        }
        segmentRanges.add(new SegmentRange(cursor, end, textSegmenter.isWordLike()));
        cursor = end;
        return true;
    }

    private record SegmentRange(int start, int end, boolean wordLike) {
    }
}
