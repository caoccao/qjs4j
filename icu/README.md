# ICU data for Javet

`icudtl.dat` is the little-endian ICU 78 data used by Javet 6.0.4's V8 15.8.62.52.
It was copied from `../google/v8/third_party/icu/common/icudtl.dat`.

- ICU revision: `2a51536dfb3b448bdf3dae70c782ea2879c90904`, pinned by [V8's DEPS](https://github.com/v8/v8/blob/15.8.62.52/DEPS).
- SHA-256: `e1ed8f674bb8449731b79cae956042da59f9ecbd37c8d3f86586a22b4836e5b2`.

Update this file together with Javet when its bundled V8 changes ICU versions. Incompatible ICU data can crash
the native runtime during locale and Temporal operations.

The number formats of qjs4j use the patterns, symbols, currencies and units of the same ICU revision. Generate them again
after an update:

```bash
python3 scripts/python/generate_number_format_data.py ../google/v8/third_party/icu
./gradlew spotlessApply
```

Chrome's copy of ICU leaves out the number formats of Kurdish and Tajik. They are in
`scripts/python/abridged_number_formats.txt`, as `derb -s - ku tg` of a complete ICU 78 prints them.
