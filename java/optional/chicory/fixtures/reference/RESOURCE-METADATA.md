# Pinned source and bundle resource metadata comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`resource_metadata_reference.calx` into that checkout's `src/`:

```sh
calx build --release src/resource_metadata_reference.calx -o /tmp/resource-metadata-reference
/tmp/resource-metadata-reference
```

The fixture executes the original `Manifest.parse`, `main_problem`,
`bundle.name_fault`, `find_clash`, `entry_max`, and
`directory_listing.read_listing` against inline synthetic metadata. It
checks why a portable name is invalid, including the ASCII and Windows
device-name cases, and the original precedence between explicit-entry
case duplicates, implicit folder case clashes, and deferred file-as-folder
clashes. The source manifest's `main` is a different lexical check: it can
accept dot segments or inner backslashes that aren't portable bundle names.
Passing that check is not permission to resolve or open one.

Java reads already-supplied typed headers, reports declaration-size
limits, and looks up the declared description and translation names by
exact spelling. The presence check follows the exact-name comparisons
in the original directory inspector; no upload or installer is run.
The original 80,000-byte description cap is a preliminary byte bound,
not acceptance of 20,000 Unicode characters or an actual text payload.
The translation cap is 450,000 bytes. The Java preview never validates
content, CRCs, signatures, actual file size, extracted paths, the entire
listing TOML, or the archive itself. No archive, file, manifest, plugin
or backend is opened in this comparison.
