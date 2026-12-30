# Native ordinary local directory listing diagnostics

Native `plugin/directory_listing.calx` `listing_of` and
`read_listing` validate the declared listing separately from the
manifest that names plugin identity and requested capabilities.
The existing bounded Java local metadata inspector formerly
checked only reserved directory IDs, release-version format,
duplicate/pinned compatibility rows and selected page contents.
It now applies the native ordinary listing rules to the typed
forms already accepted by the shared local manifest reader:

- native listing name and hard-dependency displayed text,
  required summary, category and compatibility rows;
- unknown directory/port keys, native category and tag inventory,
  count, alphabet and duplicate checks;
- HTTPS links (host, alphabet, percent escapes, no port/user/query/
  fragment), page links (path and no ZIP/JAR download), exact SPDX
  expression-form grammar, long notes, and command text/count/order;
- required port credits, duplicate credits, project page and
  license/permission, refusal of a self-declared official status;
- existing absent/no-client-install row form, required player
  declaration for a port, duplicate native row comparison and
  exact pin diagnostics after valid listing fields.

Native `DIRECTORY_CATEGORIES` order and native Unicode hidden/
blank/codepoint checks are reused. Diagnostics escape and clip
the same displayed values as native. The ordinary typed
reader's identity, canonical main/page paths, type/array/size
limits and existing unsupported table or client-mod variants
are not relaxed. The directory check is **only** at the explicit
read-only metadata inspection point on the same fully CRC/SHA-
checked physical local bundle; absence of the directory table
now reports the native missing-listing diagnostic instead of
a clean directory-metadata report. The pre-existing source/bundle
asset selector and packer use the same read-only manifest parser,
not these directory eligibility diagnostics. Page file content
remains independently checked for the existing explicit local
inspection; no directory draft is sealed or published.

Actual `LocalDirectoryListingRulesTest` built 41 canonical
physical local bundles and called the independently compiled
pinned Calx `Manifest.parse` / `listing_of` witness, comparing
every ordered problem and listing success bit against the
actual local metadata inspector. All 41 native rows matched,
4 accepted listings and 49 exact ordered diagnostics. Each
physical bundle retained its complete checksum and identical
cold metadata; the actual pinned local asset pack remains
byte-identical when a listing category is invalid. Native
source/typed manifest and the full 34-case local page-content
regressions also passed. Existing batch "clean" fixture includes
the now-required summary/category/compatibility fields; its
large 64 MiB structural gate suite was not redundantly rerun.

This is the native ordinary listing validation for the already
admitted typed metadata subset, not support for arbitrary TOML
forms, client mod tables, native directory upload/review/signing,
plugin activation, trust, capability grant or external
publication. The overall upstream directory revision remains
partial; no server performance claim.
