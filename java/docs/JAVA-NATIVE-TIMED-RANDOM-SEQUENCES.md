# native timed written-past recovery: existing stock random sequences

CAL-3247 / #1838 at native 0a957126. Native ordinary-file
`storage.rescue.older_than_world` compares nonempty current
file modified milliseconds strictly greater than the timed
mark's own modified milliseconds.

`world.random_sequences.saved_id` names the exact stock file
`data/minecraft/random_sequences.dat`. Native
`RandomSequences.pack` writes int salt, two flags only when
false (byte 0), and a compound of canonical identifiers each
with exactly `source:[L;low,high]`. Native XoroshiroRandom.of
replaces an all-zero pair by GOLDEN/SILVER, so an exact current
save cannot have emitted that pair. Permit two words including
either single zero, but never a zero pair, partial numeric
streams, default flags explicitly written true, alias/invalid
identifiers, unknown fields or noncanonical envelopes. Empty
sequences are a valid nonempty GZIP file.

The validator reads the exact current-version DataVersion/data
and structural tags only. It never constructs a generator,
creates or loans a sequence, reseeds, consumes a random draw
or changes sequence defaults. The ordinary random command,
authorization, saved owner, registry and RNG implementation
remain unchanged. Existing current physical file and exact raw
initial digest/kept before-image, lease and level identity,
retained original versus intended journal body, original timed
selection and durable replacement rules are required. A sorted,
independently checksummed random-sequences witness section extends
timed-past.bin; older formats remain identical when absent.

The physical JDK21 fixture uses actual stock random command
results and SavedWorldStart.StockRandomSequenceSave. Two sequences
on physical world seed 42 and effective salt -7 produce exactly
the 26.4.1 pinned sample/state rows: 16 command sample packets per
cut (eight per sequence), exact two-word states, default omission
and explicit false flags. A second-default variation with sequence
ID mixing disabled matches the source-derived unmixed(-7),
mix_stafford13 and next_raw/Lemire state and samples. The empty
variation draws normally, then clears both before the dirty
checkpoint. Native reset alone does not dirty an otherwise clean
save and the unchanged non-op control cannot alter the sequences.
Two physical checkpoints per fixture have exact first and final
journal bytes. Earlier/equal/later mtimes, private/cold owner
recovery, resurfaced earlier body at later mtime, and interrupted
mixed command/sequence publication all preserve the exact raw
before-image and journal and witness. Cold owner state is read
without any RNG draw and even explicit clean checkpoint leaves
its bytes, state and timestamp unchanged. Twenty-five malformed,
noncanonical, pinned, missing, unknown current, before-image and
witness controls refuse and preserve the real inputs. No native
binary or power-loss claim, no provider or general RNG authority.
