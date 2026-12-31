# Ordinary empty raid saved data

Native sources: `world/raids.calx` (`Raids.fresh`, `load`, `tick`, `pack`),
`calcite.calx` (per-level construction), `server/network.calx`
(`tick_raids`, after scheduled fluids and before ticket aging,
`save_dimension_in`), and `server/saving.calx` (`Save.DimensionData`).
This ports the empty-map saved-data owner of CAL-170, not active raids.

The ordinary verified local stock world has one owned bank per opened vanilla
dimension. A missing file is dirty from construction; each running level turn
increments its own signed wrapping i32 counter. A clean bank is marked every
200 turns, including with the raids game rule off. A dirty checkpoint writes
the *current* count, not the last divisible cut. Paused turns don't count;
clean elapsed turns are not retained on cold reload. Only the already
constructed ordinary save owner can publish the exact current NBT envelope.
No special active-world boot-save phase or cross-file native journal order is
claimed.

The only loaded shape has precisely current `DataVersion`, `data` with
`next_id` and `tick` int tags. Native omits its default empty raid list. No
nonempty raid, explicit-default/noncanonical list, unknown field, old version,
corrupt file, external provider, dynamic/managed realm, active PREGEN or peer
path is admitted. Once an unsupported roster is observed, the local bank is
retired rather than publishing a stale cut. There is no raid creation or RNG,
mob authority, player authorization change, nor broader replay/repair path.
With strict Unix identities unavailable, retain the previous no-owner
behavior. Existing exclusive dimension directory creation is used only for
the fixed stock saved-data folder; no alternative path is accepted.

The actual private replacement stage is forced and verified against its
original physical identity, original destination/parent identities, and (under
the existing rescue owner) complete typed durable journal record before the
rename. A same-byte foreign stage is refused; uncertainty retains the journal.
Existing generic saved-data handling and recovery guards are unchanged.

## Evidence

* `StockEmptyRaidsSaveTest` opens physical saves for Overworld, End and Nether.
  It proves fresh, clean/dirty cadence, signed wrap, four unsupported source
  refusals, retired owner, actual halted JVM after journal-before-rename,
  same-byte foreign stage refusal, exact cold replay and healthy retirement.
* `stock_empty_raids_data_fixture.calx` runs the pinned native compiler's
  actual `Raids` and `Saving.Save.DimensionData` source. All five complete
  decompressed NBT envelopes are byte-identical (55 bytes each, 275 bytes
  total) to the Java physical files. Every native journal key/tick and
  decompressed body is independently compared. The Overworld stores 0, 217,
  400; the End preserves next ID 7 and stores 202; the Nether preserves next
  ID 22, wraps and stores -2147483598.
* `OnlineEmptyRaidsDataTest` executes the real `OnlineWorldFactory` three
  dimension local owner. Raids rule disabled; 21 paused turns don't count.
  First owned checkpoint stores 12, an ordinary checkpoint at 199 leaves it
  untouched, the real periodic cut stores 207 and ordinary stop stores 403.
  All three physical saved files and existing rescue retirement are checked
  again on cold reopen. This is a no-peer stock runtime witness only.

These results do not establish active raid lifecycle, raid waves, effects,
raider AI or general server parity. No wall/CPU speedup is claimed.
