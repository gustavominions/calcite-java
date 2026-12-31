# detached ordinary stock display own-data projection

Pinned Calx `0a957126`, `world.display::Prop.load_display`,
`save_display`, `transformation_of`, and `math.joml::svd_decompose`
(CAL-484 and CAL-515). The actual current `ItemEntityAnvil.Snapshot`
now offers a read-only typed projection of the three stock display
root kinds (block, item and text) in physical source row order.
The original root, body fields, UUID, arbitrary opaque fields and
unresolved content remain authoritative and unchanged. This is the
own-data adapter, **not** an entity constructor, a whole entity save
or a replacement for the physical original. Marker/interaction and
unknown entity roots are not interpreted by it. No live admission,
body ticking, actor/interaction, permissions, network value dispatch,
content resolution, player lookup or mutation is enabled.

The native own transformation has translation, left quaternion,
scale, and right quaternion. The compound route accepts the native
numeric VECTOR3F/QUATERNIONF list or array prefixes, normalizes the
component quaternion (nested float products/sums), and supports the
actual angle-axis conversion without inventing axis normalization.
Any wrong compound field or incomplete/nonnumeric list uses the
source identity fallback. Native lists validate the complete logical
sequence, including trailing elements; only their required prefix
needs allocating. The actual row-major MATRIX4F input uses the first
16 valid numbers and divides the 3×3 and translation by homogeneous
w. Its five Jacobi passes and three ordered QR Givens rotations,
float-vs-double threshold checks, square-root/sine/hypot rounding,
signed scales and conjugated right quaternion are ported directly
from the pinned native source. There is no alternate SVD, generic
polar decomposition, FMA, extra normalization or sorting of singular
values. Zero quaternion or homogeneous/singular matrix follows the
actual source calculation, including exceptional floating-point
results; canonical saved NBT follows native FloatTag zero/NaN
serialization rather than inventing an identity fallback.

Own scalar fields preserve the exact source defaults, the
`getIntOr` floor versus CODEC.INT truncation distinction, low-byte
numeric booleans, the source billboard/item context/alignment names,
teleport duration clamped to 0..59, valid two-channel brightness and
text style fields. The source `start_interpolation` is retained as a
transient projection, not a saved field. Block/item/text payloads are
kept as **unresolved raw content** separate from the canonical own
scalar/transform subpayload. No stock item, block, component or custom
registry resolver is added, and the projection is never implicitly
written alongside an entity checkpoint.

## actual native and physical proof

`java/tools/reference/stock_display_payload_fixture.calx` runs real
pinned native `Prop.loaded` and `Prop.saved`, including physical NBT
encode/decode before loading. It captures the native own scalar/transform
NBT subcompound, native transient delay, unresolved content and 14
native f32 transform values (NaNs canonicalized as native saved
NBT does; all non-NaN words retain their actual raw bits). Build at the
pinned native revision using compiler
`d41d6e119a66983359184bdde464281da7c4debb`, release x86-64-v3;
execute once without arguments to generate the source TSV.

There are **438 exact actual native typed payloads** across the three
kinds, 384 general matrices and 54 authored cases: default/identity,
compound and angle-axis, mixed numeric/array prefixes and invalid
suffixes, reflected and singular matrices, homogeneous scale,
zero quaternion/zero homogeneous input, exact float/double numeric
coercion, brightness/default and subtype styles. All 6,132 native
transform words per pass and canonical own NBT bytes match; unresolved
raw content has identical bytes. `StockDisplayPayloadTest` writes the
actual input roots to a signed-coordinate physical current entity
sidecar and then inspects it read-only before and after physical cold
reopening. It checks **876 actual physical/cold display rows** in
original order, 24 interleaved opaque unknown roots, unchanged complete
MCA bytes and timestamp, unchanged original physical root/digest and
no construction for an absent sidecar.

Native TSV SHA-256:
`a1edf2e0f5cb7d329c2cac4b2084f04346a5aa4d64ec6680b7a9397e17d6aa80`.

This establishes only the detached already-known stock display
own-data source; native live Prop admission, content semantics,
network interpolation/tracking, actual marker/interaction ownership,
full body load/save and whole-server parity remain separate.
