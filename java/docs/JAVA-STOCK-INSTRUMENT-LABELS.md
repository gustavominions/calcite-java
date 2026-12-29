# stock instrument descriptions

Calx `0a957126` native `registry/codecs.calx::registry_codec` and
`registry/network.calx::network_codec` read the sound holder, nonnegative
use duration, positive range, optional nonnegative durability damage
(default 0, omitted) and description. The ordinary world previously
refused instrument files even for the eight already-owned stock named
item ordinals.

The physical selected-pack owner now admits just the passive description
of those eight identities, with a pristine authenticated source snapshot.
It checks the named stock item ordinals and compares every other field
of the decoded network compound against the pinned stock value. A change
to sound, duration, range or durability is refused before returning a
bound snapshot. The detached generic registry probe remains outside
this specific owner. No new ID, item/holder schema, sound playback,
gameplay, packet admission, or permission is added.

The native fixture independently reads all eight instrument definitions
from the local pinned stock archive and substitutes authored plain,
styled, keybind, translatable, sprite and list labels. One explicitly
encodes the omitted zero durability default. The full native network
codec emits 1,155 bytes across eight values; four malformed-field
diagnostics match exactly. The previous production owner refused the
first otherwise valid stock label input.

`StockInstrumentLabelsTest` checks the eight actual selected files in an
initialized local ordinary world. Two cold opens compare 4,620 native
NBT bytes in full and compact configuration responses. Every old
instrument ordinal and unrelated registry/tag packet remains identical.
Seven physical controls reject changes to the four non-label fields,
a nonpristine source, a new identity and removal of a stock identity.
A cold repair returns the same accepted bytes. Pack files and saved
world-generation settings stay unchanged.

Native reproduction with disposable pinned source/stock JAR:

    cp java/tools/reference/stock_instrument_labels_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/stock_instrument_labels_fixture.calx -o "$fixture")
    "$fixture" "$stock_jar" > "$result"
    cmp "$result" java/src/test/resources/calcite/pack/stock-instrument-labels-native.tsv

No asset audio or recording is bundled or generated.
