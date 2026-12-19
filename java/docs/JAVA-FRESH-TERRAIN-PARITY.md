# Fresh terrain reference replay

The detached fresh-world entry point can be checked against the sealed
26.4.1 carver corpus. The replay selects ordinary default-carver cases with
in-bounds coordinates, including fixed and checkerboard biome sources.
Structures are explicitly disabled. Each Java result uses the same binary
chunk format as the reference, including generation heightmaps and fluid
marks. The optional handoff check also compares assembled blocks to the
generated column once per settings value.

The report records the original Calcite, live Vanilla, published and Java
digests separately for each case. It identifies the native receipt, compiled
classes, assets and host. The pinned checkout is read through Git objects for
the corpus and goldens. A mismatch makes the command fail after writing the
report. Adapter or process failures stop the replay immediately.

The built-in density replay also records separate Calcite, Vanilla and Java
digests, both per case and in aggregate. These synthetic samples are distinct
from the sealed carver cases. Neither result measures the synced reference.

## Run after building

Use JDK 21, Python 3.11+, the pinned original checkout, a native release rig
and its receipt, and the original Vanilla launcher. See
[the cross-platform setup](JAVA-CROSS-PLATFORM-ORACLE.md) and
[carver assets](JAVA-CARVERS.md). On Windows use native Windows executables
and a native receipt. Run from the repository root, using absolute paths for
local inputs. The following PowerShell variables refer to those local files
and directories.

```powershell
python java/tools/reference/verify-fresh-terrain.py `
  --upstream $Upstream --native $Native --receipt $Receipt `
  --vanilla $Vanilla --classes $Classes --surface-assets $Surface `
  --carver-assets $Carvers --scratch $Scratch --report $FreshReport --handoff

python java/tools/reference/verify-terrain-density.py `
  --upstream $Upstream --native $Native --receipt $Receipt `
  --vanilla $Vanilla --classes $Classes --scratch $Scratch --report $DensityReport
```

For a multi-argument Vanilla JVM launcher, use
`--vanilla-command-file $LauncherJson` with a UTF-8 JSON array containing
the executable and arguments from the upstream launcher instructions. Use
absolute paths in that array because the replay runs in a scratch directory.
The density verifier currently accepts an executable launcher path.

## Coverage limits

The fresh replay exercises terrain generation and selected handoff block
checks. It does not compare biome palettes to an independent handoff reference,
or verify structure density adjustments, template placement, feature
decoration, block entities, lighting or persistence. The separate structure
placement probe covers starts and placement decisions, and does not establish
end-to-end template placement parity. Independent stage-level references for
those paths remain necessary. No results are claimed until the replays run
on each target host.
