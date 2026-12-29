# Native stock inside-contact geometry

`InsideContactGeometry` ports the pure native `world.inside.inside_shape`
and `swept_into` functions of the pinned Calx 0a957126 source, adjacent
to the CAL-3051/CAL-3242 movement/inside owners. The stock registry is
immutable. An empty shape result denotes vanilla's usual whole-block
inside, not an absent collision. Special interiors include:

- Powder snow only above the strict 2.5 fall threshold, retaining the
  promoted 0.9f32 top.
- End portal (6..12 pixels).
- Attached and loose tripwire with their distinct inside heights.
- Water, powder snow and lava cauldrons (six wall/fill and eight foot
  boxes in the precise native iteration order).

The swept body query computes the native center using the original
lerp, then translates each local shape face and expands it by half
the body size minus epsilon. The translated raw extents must not be
resorted for tiny/degenerate movers. The origin/endpoint containment
is half-open, whereas the native center-origin test is inclusive.
Both use the same strict native segment-face clip as the direct
inside traversal; no block or fluid query occurs.

The local CPU fixture `java/tools/native_inside_contact_geometry.calx`
uses native stock Facts and the actual `inside_shape`, `swept_into`,
and `box_clip` functions; for the private `center_hits_box` it compares
the source inclusive-origin predicate and the real native clip.
The independently generated Java transcript matches every byte:

- 37,840 stock states with three fall thresholds each (113,520).
- 409 nonempty special shape records; 682 ordered raw AABBs.
- 8,276 swept-contact scenarios and 14,204 shape queries, with signed
  seams, near-world-border coordinates, exact faces, tiny and
  degenerate bodies.
- 1,992 swept-body hits, 540 center hits, 423 clip points.
- 676,816 bytes, SHA-256
  `db4addb886819752ee6b07692ad6bbc2a4327cfb59fed0365380f124df02c07e`.

The Java test verifies the independently sampled native digest on
every run and accepts an optional local native transcript for direct
byte comparison. This is an offline geometry primitive only: there
are no block/fluids queries, callbacks, tickets, live body authority
changes, or claims about general block-contact effects.
