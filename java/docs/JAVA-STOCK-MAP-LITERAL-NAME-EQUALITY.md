# native literal banner name equality

Native `world/maps.calx` keeps a banner's raw saved optional name
(`lenient_name`) but compares `same_banner` with `same_name`, which parses
`chat/component.calx` Components and compares them. The raw NBT tag type
is not the component identity.

The bounded existing literal-only owner now compares plain saved string,
plain `{text: string}`, explicit `{type: "text", text: string}`, and
bounded ordinary singleton component lists. Those exact forms all parse
as the same unstyled text component with no siblings. This comparison
does not normalize or overwrite retained saved names: the native raw
saved list/index is still preserved until an actual native replacement
or removal. It neither unwraps arbitrary compounds nor accepts any
style, extra sibling, multi-element component list, translation, keybind,
interactive content or dynamic/guest source. Absent and empty-string
names remain distinct.

The actual current physical banner's name is still the same bounded
canonical literal supplied by the existing active FULL banner owner.
No more physical block-entity forms, tickets, reads, item-use authority,
carrier/guard permissions or recipients are admitted. The ordinary
non-ceiling raster check retains a raw saved plain equivalent unchanged;
the actual map-on toggle removes a same-dye/same-semantic-name key
rather than replacing it just because NBT shape differed. A changed
literal uses the actual canonical current name for the new marker.

Physical witnesses:
* Four tracked/untracked locked End/Nether worlds, 24 actual main-hand
  item-use successes and statistics, eight existing recipients. The
  first toggle removes a raw saved singleton typed literal that equals
  the physical active banner's canonical StringTag (seeded as a plain
  compound CustomName). Other retained raw names and later actual
  canonical replacements have exact live/cold marker and journal bytes.
* Three physical End raster scenarios preserve the same raw singleton
  typed retained name through the real held check_banners, including
  marker-only and combined dirty commits and the unchanged rich-name
  atomic refusal.
* The existing physical unlocked tracking/nontracking owner, exact
  drawing/marker cadence, and item-use guard proof remain intact.

No generic rich text equivalence, broader name admission or full
world/map lifecycle is claimed.
