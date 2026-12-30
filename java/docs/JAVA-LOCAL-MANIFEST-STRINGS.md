# Native local manifest string/key forms

The pinned Calx `std/toml.calx` functions `parse`, `key_part`,
`basic`, `literal`, `multi_basic`, `multi_literal` and `escape`
normalize CRLF, read quoted keys and the complete basic-string escape
family (ASCII escapes and 4/8-hex Unicode scalar values), and handle
multiline delimiters, their first newline, trailing extra quotes and
basic-string line continuation. Native `plugin/manifest.calx`
consumes decoded fields, and `plugin/resource_assets.calx` uses the
decoded directory description/translation names as exact asset
exclusions.

Java's existing bounded local read-only typed manifest owner now
recognizes those string forms, quoted spellings of previously
admitted bare keys, and separately quoted components/whitespace in
the already supported table headers. Keys are decoded before
duplicate detection; a literal quoted dot cannot become a table
separator. The original byte/value/array limits and admitted
tables/types are unchanged. Invalid raw controls, BOM, lone CR,
unclosed/malformed escapes, non-ASCII hex, invalid Unicode scalar
values and decoded unsafe identity/path fields refuse. Root ID,
dependencies, main path, data-folder and page exclusion validation
remain the same validation of the decoded strings. No arbitrary
dotted key assignment, inline/other table, general TOML type,
manifest loading, capability grant, external path lookup, upload
or execution is introduced.

The existing pinned native `local_typed_manifest_fixture.calx`
binary actually ran `Manifest.parse`, `listing_of`,
`resource_assets.snapshot` and `merge` for both the original
and quote/escape/multiline manifest cases. Both runs matched all
13 decoded rows and the complete 338-byte native stored ZIP
SHA-1 `0661da8439793fb54978530ec19c3cd427061bac`. The actual
typed local bundle writer, inspected physical pinned bundle and
selected bundle asset ZIP also produce identical expected metadata
and asset bytes. Cases include decoded quoted ID/dependency/header
keys, escaped path separators and extension, supplementary Unicode,
raw CRLF, multiline quoted text with continuation, literal end
quote, and unchanged typed request fields. Additional lexical
tests exercise all basic escapes, raw tab, extra end quotes,
duplicate decoded keys/tables, invalid scalar/escape forms,
multiline break, malformed raw newline, reserved decoded ID,
escaped traversal and invalid main path.

`LocalSourceAssetManifestTest` also verifies the actual two-source
physical builder preserves its complete 622-byte merged ZIP
SHA-1 `ee5f378b82bc191d107b68f0a8cbab46d5fee6e6` when selected
manifest permissions remain identical but its string/key spelling
changes. The actual production local pinned holder served the
pack, committed its replacement, refused the retired URL, and
served the exact published ZIP in the clean cold successor despite
mutations of the caller artifact and selected manifest source.
No plugin code or path from manifest is executed or served
directly, no additional trust is assigned. This closes the
specified string/key grammar gap for the existing local asset
owner, not general TOML parsing or native plugin loader/hot
restart authority; no whole revision or speed claim.
