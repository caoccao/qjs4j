package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class JSTypedArrayTest extends BaseJavetTest {
    private void assertSubarrayViews(String code) {
        JSTypedArray source = (JSTypedArray) resetContext().eval(code);
        // begin, end, expected relative offset, expected length
        int[][] ranges = {{1, 3, 1, 2}, {-3, -1, 1, 2}, {-99, 99, 0, 4}, {3, 1, 3, 0}, {99, 100, 4, 0},
                {Integer.MIN_VALUE, 0, 0, 0}};
        for (int[] range : ranges) {
            JSTypedArray view = source.subarray(range[0], range[1]);
            assertThat(view).isExactlyInstanceOf(source.getClass());
            assertThat(view.getBuffer()).isSameAs(source.getBuffer());
            assertThat(view.getByteOffset()).isEqualTo((1 + range[2]) * source.getBytesPerElement());
            assertThat(view.getLength()).isEqualTo(range[3]);
        }
        JSTypedArray view = source.subarray(1, 3);
        view.setElement(0, 7);
        assertThat(source.getElement(1)).isEqualTo(7);
    }

    /** Accesses for a class that a compiler expects do nothing for any other receiver or index. */
    @Test
    public void testAccessByClass() {
        for (String name : new String[]{"Int8Array", "Uint8Array", "Uint8ClampedArray", "Int16Array", "Uint16Array",
                "Int32Array", "Uint32Array", "Float16Array", "Float32Array", "Float64Array"}) {
            JSValue array = context.eval("new " + name + "([1, 2, 3])");
            assertThat(JSTypedArray.getNumber(array, array.getClass(), 2)).as(name).isEqualTo(3);
            assertThat(JSArray.isDenseNumber(JSTypedArray.getNumber(array, array.getClass(), 3))).as(name).isFalse();
            assertThat(JSArray.isDenseNumber(JSTypedArray.getNumber(array, array.getClass(), -1))).as(name).isFalse();
            assertThat(JSArray.isDenseNumber(JSTypedArray.getNumber(array, JSArray.class, 0))).as(name).isFalse();
            assertThat(JSTypedArray.tryPutNumber(array, array.getClass(), 1, 300.7)).as(name).isTrue();
            context.getGlobalObject().set("stored", array);
            assertThat(context.eval("stored[1] === new " + name + "([300.7])[0]")).as(name).isSameAs(JSBoolean.TRUE);
            assertThat(JSTypedArray.tryPutNumber(array, array.getClass(), 3, 1)).as(name).isFalse();
            assertThat(JSTypedArray.tryPutNumber(array, array.getClass(), -1, 1)).as(name).isFalse();
            assertThat(JSTypedArray.tryPutNumber(array, JSArray.class, 0, 1)).as(name).isFalse();
            assertThat(((JSTypedArray) array).acceptsNumber(2)).as(name).isTrue();
            assertThat(((JSTypedArray) array).acceptsNumber(3)).as(name).isFalse();
        }
        JSTypedArray shared = (JSTypedArray) context.eval("new Uint8Array(new SharedArrayBuffer(8))");
        assertThat(shared.acceptsNumber(1)).isFalse();
        assertThat(JSTypedArray.tryPutNumber(shared, shared.getClass(), 1, 1)).isFalse();
        assertThat(((JSTypedArray) context.eval("new BigInt64Array(8)")).acceptsNumber(1)).isFalse();
        assertThat(((JSTypedArray) context.eval("const gone = new Uint8Array(8); gone.buffer.transfer(); gone"))
                .acceptsNumber(1)).isFalse();
        JSValue first = context.eval("const buffer = new ArrayBuffer(64); new Uint8Array(buffer, 8, 8)");
        assertThat(JSTypedArray.sharesElements(first, first)).isTrue();
        assertThat(JSTypedArray.sharesElements(first, context.eval("new Float64Array(buffer)"))).isTrue();
        assertThat(JSTypedArray.sharesElements(first, context.eval("new Uint8Array(64)"))).isFalse();
        assertThat(JSTypedArray.sharesElements(first, context.eval("[1]"))).isFalse();
        assertThat(JSTypedArray.sharesElements(first, null)).isFalse();
    }

    @Test
    public void testConstructorBufferConversionOrder() {
        assertStringWithJavet("""
                (() => {
                  const C = Int8Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Int16Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Int32Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Uint8Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Uint8ClampedArray;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Uint16Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Uint32Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Float16Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Float32Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = Float64Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = BigInt64Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""", """
                (() => {
                  const C = BigUint64Array;
                  const buffer = new ArrayBuffer(4 * C.BYTES_PER_ELEMENT);
                  const log = [];
                  const offset = { valueOf() { log.push('offset'); return C.BYTES_PER_ELEMENT; } };
                  const length = { valueOf() { log.push('length'); return 2; } };
                  const view = new C(buffer, offset, length);
                  let error;
                  try {
                    new C(buffer, { valueOf() { log.push('invalid'); return -1; } }, length);
                  } catch (e) { error = e.name; }
                  return [log.join(','), error, view.length, view.byteOffset,
                    view.buffer === buffer, Object.getPrototypeOf(view) === C.prototype].join('|');
                })()""");
    }

    @Test
    public void testConstructorSources() {
        assertStringWithJavet("""
                (() => {
                  const C = Int8Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Int16Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Int32Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Uint8Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Uint8ClampedArray;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Uint16Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Uint32Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Float16Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Float32Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = Float64Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = BigInt64Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""", """
                (() => {
                  const C = BigUint64Array;
                  const values = C.name.startsWith('Big') ? [1n, 2n, 3n] : [1, 2, 3];
                  const original = new C(values);
                  const sources = [values, original, { 0: values[0], 1: values[1], length: 2 },
                    new Set(values), values.values()];
                  const results = sources.map(source => {
                    const array = new C(source);
                    return [array.constructor === C, Object.getPrototypeOf(array) === C.prototype,
                      array.buffer !== original.buffer, Array.from(array, String).join(',')].join(':');
                  });
                  results.push(new C().length, new C(2).length, new C('2').length);
                  return results.join('|');
                })()""");
    }

    @Test
    public void testFixedViewBoundsAfterConversion() {
        assertStringWithJavet("""
                (() => {
                    const buffer = new ArrayBuffer(8, { maxByteLength: 16 });
                    const fixed = new Uint16Array(buffer, 0, 2);
                    const tracking = new Uint16Array(buffer);
                    const log = [];
                    tracking[2] = 1234;
                    fixed[2] = 5678;
                    log.push(fixed[2], tracking[2]);
                    fixed[0] = { valueOf() { buffer.resize(2); return 42; } };
                    log.push(fixed[0], tracking[0]);
                    fixed[1] = { valueOf() { buffer.resize(16); return 0x1234; } };
                    log.push(fixed[1], tracking[1]);
                    return JSON.stringify(log);
                })()
                """);
    }

    @Test
    public void testLengthTrackingAndFixedBufferViews() {
        assertStringWithJavet("""
                (() => {
                  const C = Int8Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Int16Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Int32Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Uint8Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Uint8ClampedArray;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Uint16Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Uint32Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Float16Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Float32Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = Float64Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = BigInt64Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""", """
                (() => {
                  const C = BigUint64Array;
                  const bytes = C.BYTES_PER_ELEMENT;
                  return [false, true].map(shared => {
                    const buffer = shared
                      ? new SharedArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes })
                      : new ArrayBuffer(4 * bytes, { maxByteLength: 8 * bytes });
                    const tracking = new C(buffer, bytes, undefined);
                    const fixed = new C(buffer, bytes, 2);
                    if (shared) buffer.grow(6 * bytes); else buffer.resize(6 * bytes);
                    return [tracking.length, fixed.length, tracking.buffer === buffer,
                      tracking.byteOffset, fixed.byteOffset].join(':');
                  }).join('|');
                })()""");
    }

    @Test
    public void testSubarrayPreservesTypeAndSharesBuffer() {
        assertSubarrayViews("""
                (() => {
                  const C = Int8Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Int16Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Int32Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Uint8Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Uint8ClampedArray;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Uint16Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Uint32Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Float16Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Float32Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = Float64Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = BigInt64Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
        assertSubarrayViews("""
                (() => {
                  const C = BigUint64Array;
                  return new C(new ArrayBuffer(6 * C.BYTES_PER_ELEMENT), C.BYTES_PER_ELEMENT, 4);
                })()
                """);
    }

    @Test
    public void testUint8ArrayIndexedAccess() {
        assertStringWithJavet("""
                (() => {
                    const bytes = new Uint8Array([99, 255, 128, 0, 88]);
                    const a = bytes.subarray(1, 4);
                    const log = [a[0], a[1], a[-1], a[3]];
                    a[-1] = a[3] = 17;
                    for (const x of [-1.75, 256, 2 ** 32 + 257, NaN, Infinity, -0]) {
                        log.push(a[0] = x, a[0]);
                    }
                    for (let i = 0; i < 256; i++) {
                        a[i & 1] = (a[(i + 1) & 1] + i) & 255;
                    }
                    try { a[2] = 1n; } catch (e) { log.push(e.name); }
                    return JSON.stringify([log, ...bytes]);
                })()
                """, """
                (() => {
                    const buffer = new ArrayBuffer(4, { maxByteLength: 8 });
                    const fixed = new Uint8Array(buffer, 1, 3);
                    const tracking = new Uint8Array(buffer, 1);
                    const log = [];
                    fixed[0] = 255;
                    fixed[0] = { valueOf() { buffer.resize(2); return 5; } };
                    log.push(fixed[0], tracking[0]);
                    tracking[3] = { valueOf() { buffer.resize(6); return 384; } };
                    log.push(fixed[0], tracking[3]);
                    tracking[-1] = { valueOf() { log.push('invalid'); return 3; } };
                    fixed[1] = { valueOf() { buffer.transfer(); return 4; } };
                    log.push(fixed[1], tracking[0]);
                    return JSON.stringify(log);
                })()
                """, """
                (() => {
                    const page = 1 << 20;
                    const buffer = new SharedArrayBuffer(page, { maxByteLength: page + 2 });
                    const view = new Uint8Array(buffer, page - 1);
                    const bytes = new Uint8Array(buffer);
                    view[0] = 128;
                    const log = [bytes[page - 1], view[1]];
                    buffer.grow(page + 2);
                    view[1] = 255;
                    bytes[page + 1] = 258;
                    return JSON.stringify([...log, view[0], bytes[page], view[2]]);
                })()
                """);
    }
}
