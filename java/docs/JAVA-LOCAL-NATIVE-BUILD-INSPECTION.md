# Local native build metadata inspection

The separate optional read-only command:

```sh
java -jar calcite.jar --inspect-plugin-builds LOCAL_CALCITE
```

uses the existing D2686 local structural preflight and its bounded
canonical ZIP layout, per-entry CRC/size and full archive SHA-256.
The original `--inspect-plugin-upload` structural-only mode is unchanged.

The native build check follows `plugin/directory_inspect.calx`
`target_entry`, `format_problem`, and `native_check`, and the pinned
Calx `std.plugin.file` descriptor reader. It recognizes the six native
target names with the exact extension, checks little-endian 64-bit
ELF/PE32+/Mach-O native file type and architecture, and reads the
native descriptor head as file data. Duplicate, incomplete, unknown
or malformed claims remain unknown; incompatible descriptor ABI/size
produces a problem. File format alone is not an executable validation.
Every native build still needs explicit trust. The original
"Safe Native Calx" / "Trusted Native" descriptor classifications
are displayed expressly as self-reported metadata, not authorization.
Nothing maps, loads, executes, installs, uploads or configures a plugin.

The reader consumes the same CRC-checked inflated pieces as the existing
preflight, with fixed 64-byte initial header, 26-byte PE header window and
16-byte descriptor tail. It keeps at most the first two matching
descriptor offsets and never buffers the entire library. The old global
128 MiB, 8,192 entries, and 100 problem limits remain. Corrupt ZIP bytes
still refuse rather than producing metadata. A Wasm entry's presence
is noted; its import contract and engine validation are outside this
native-specific mode, as are full TOML/listing, approvals and store
acceptance.

Independent witness: compile a genuine inert Calx test plugin with the
pinned compiler and `--plugin`, and compile
`java/tools/reference/local_native_build_inspection_fixture.calx`
in the native Calcite repository. Run
`LocalNativeBuildInspectionTest GENUINE_SO NATIVE_REFERENCE`.
The Java test compares the native scanner for all six target keys and
an actual compiler-produced shared object, plus inert nonexecuted
header data. It uses real canonical bundles and the production CLI,
checks a PE header crossing the 64 KiB boundary, descriptor scans over
different chunk boundaries, an ambiguous claim downgrade, exact SHA,
wrong target/path and absent-build reports, and unchanged structural
mode. No executable is run as part of native inspection.
