# material column scope

Reuse the existing pinned pure horizontal corner memo across a single
chunk's two vertical material halves. Only ordinary stock Overworld or
Amplified multi-segment unblended generation enters the explicit scope;
always release it in finally. No chunk output or cross-world cache, no
changes to raw density API. 11 full physical chunk traces and all 83
sealed terrain cases were exact, including after the stricter admission
guard.

Longwarm paired CPU median27.333→25.000 ms; wall27.852→25.598 ms.
Independent pinned repeat 22.559→22.247 ms vs Calx10.845 ms, a modest
1.38% same-run improvement. Both repeated runs preserve the exact cases;
the ranges overlap, and the repeat was before tightening fallback
admission (the timed stock cases still qualify). No TPS claim.
