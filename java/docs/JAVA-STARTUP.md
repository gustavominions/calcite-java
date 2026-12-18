# Startup compatibility

This slice follows the original Calcite revision `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.

- `OrderedProperties`: ordered values and sorted LF serialization, continuation,
  escaped separators, Unicode, error handling, and UTF-8 with ISO-8859-1
  fallback. Direct fixtures follow `src/test/properties.calx`; a seeded
  differential test also compares 4,000 inputs with JDK `Properties.load`.
- `ServerArguments`: Calcite and vanilla argument splitting, abbreviated
  options, short option clusters, duplicate and conversion errors, and
  original help text. Fixtures follow `src/test/options.calx` and
  `src/test/options_split.calx`.
- `EulaFile`: reads operator-supplied agreements and preserves the original
  safe first-run default (`eula=false`). Tests use only temporary files.

These classes do not switch the development entry point to the original
startup flow. Property normalization (including generator settings), actual
option handlers, and startup ordering still need porting and integration.
