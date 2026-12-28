# ICU data for Javet

`icudtl.dat` is the little-endian ICU 78 data used by Javet 6.0.5's V8 15.9.128.65.
It was copied from `../google/v8/third_party/icu/common/icudtl.dat`.

- ICU revision: `b09986242cfb165b9111ade98be6b042ef973b86`, pinned by [V8's DEPS](https://github.com/v8/v8/blob/15.9.128.65/DEPS).
- SHA-256: `eccdb4c815b98d90dba72c85f156ca3ced5a2625923655f50d8702217951d15c`.

Update this file together with Javet when its bundled V8 changes ICU versions. Incompatible ICU data can crash
the native runtime during locale and Temporal operations.

qjs4j has the data of the same ICU revision for formats, lists, relative times, collation, segmentation, names, scripts
and locale identifiers. Generate it again after an update:

```bash
python3 scripts/python/generate_number_format_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_date_format_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_zone_name_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_display_name_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_likely_subtags.py ../google/v8/third_party/icu
python3 scripts/python/generate_locale_alias_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_script_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_collation_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_text_format_data.py ../google/v8/third_party/icu
python3 scripts/python/generate_segmentation_data.py ../google/v8/third_party/icu
./gradlew spotlessApply
```

Chrome's copy of ICU leaves out the formats and most names of Kurdish and Tajik. They are in
`scripts/python/abridged_locales.txt` and `scripts/python/abridged_language_names.txt`, as `derb -s - ku tg` and
`derb -s icudt78l-lang ku tg` of a complete ICU 78 print them.
