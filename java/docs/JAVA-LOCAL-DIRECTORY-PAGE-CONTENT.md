# Local directory page content

Native `plugin/directory_inspect.calx` reads the actual selected
description and translation files from the checked bundle, keeps
only bounded content, and verifies CRC/size even for an oversized,
unselected or invalid file. `plugin/directory_listing.calx`
`description_of`, `long_text`, `text_problem`,
`translations_from_bytes` and `translations_of` define the page
content. Before, the explicit Java local metadata inspector only
checked selected file existence and byte limits.

The actual checked archive owner now pre-reads its already
structurally admitted ≤16 KiB manifest on the same held channel
to find the two decoded, canonical page names. It revalidates this
manifest during the ordinary full-stream archive checksum and
local/central/CRC verification, including when the selected assets
precede plugin.toml. An invalid pre-read manifest does not permit
skipping the previous full structural pass. Only the selected
description (≤80,000 bytes) and translations (≤450,000 bytes) are
kept; all other data and oversized pages are still streamed and
checked. No extraction, directory path from a JSON/text field,
new trust, provider authority or upload.

Description content is strict UTF-8, CRLF normalized to LF, nonblank,
at most 20,000 Unicode scalar values. The native Unicode 16 hidden
ranges, C0/C1, legacy section sign, line/paragraph separators and
interlinear annotations are refused, with tabs and line feeds
allowed for long text. Native blank-space and CR-only-before-LF
rules are preserved. Translation JSON is a complete strict document
with ≤32 nested containers and unique decoded object keys; only
the native seven locales and name/summary/description strings are
admitted. Short text has the native 256-codepoint bound. Long
translated description uses the same 20,000-character normalization.
Empty locale objects are removed as in Calx. The returned immutable
checked page content is separate from metadata diagnostics and is not a
directory listing approval. The listing/translation diagnostics use
native field names and semantic reasons, safely escaped; malformed
JSON/surrogate errors retain this Java reader's lexical wording and
positions rather than claiming native lexical diagnostic identity.

Actual `LocalDirectoryPageContentTest` builds 34 physical canonical
bundles using the existing local producer, including selected
files physically before plugin.toml, exact 80k/20k/256/450k boundaries,
invalid UTF-8, hidden/blank/CR cases, invalid locale/value/field,
duplicate decoded names, strict depth, malformed JSON and
surrogate escapes. The independently executed native reference
`local_directory_page_fixture.calx` calls the actual
`description_of`, `translations_from_bytes`, and native
`directory_canonical.canonical`: 33 native rows, 31 exact normalized
result/semantic diagnostic comparisons, two actual lexical refusals
with different reader wording. Oversize 450,001-byte translation
is refused by the source owner's native outer limit before retention.
Valid local results match across cold reopens and full physical
archive SHA-256 checks; invalid page content is never represented as
a healthy checked page. Missing files, corrupt oversized selected
and corrupt unselected data retain the original structural refusal,
including corruption before a malformed manifest. The actual pinned
local player asset ZIP still excludes both directory-only page files.
Existing typed manifest/physical bundle/source native-reference
regression passed.

This closes the bounded local native page-content check of directory
metadata, not the native directory service, complete listing schema,
upload/signing/trust, plugin loading or publication. No new
whole-revision or server performance claim.
