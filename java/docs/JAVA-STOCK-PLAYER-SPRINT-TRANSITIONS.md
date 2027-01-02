# Stock held dry/water sprint continuity

Pinned upstream: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`. This joins the already real dry sprint, wet
sprint/swim, grounded water and dry-exit source owners.

- The same onPos(.2F) particle plan is now used for either continuing
  dry or entering water. Its actual preceding dry/wet base comes from
  the environment's completed native-equivalent body. Dry-to-wet
  still reads the old support at the current physical terrain cut:
  the ordinary drawn stone floor takes two private nextDouble draws;
  actual air or plain water does not. A differing-height support has
  to prove an ordinary unit floor, not a guessed fence or shape.
  This is before the actual base fluid peek, SPLASH draws/sound,
  base air, body random loan, motion and STEP/SWIM. Wet-to-dry
  suppresses the particle by the native previous in-water flag.
- A proved wet→dry command continuation retains the old short swim
  dimensions (or ordinary standing dimensions) through the existing
  actual dry collider and inside source, with native swimming=false.
  The source must certify the entire desired standing shell at the
  temporary feet. Its one-shot pose receipt settles standing before
  absSnapTo; accepted sprint flag/modifier revisions persist or are
  removed by the actual existing command. Actual dry fluid peek and
  pre-body +4 air recovery remain in the same source. No arbitrary
  low-ceiling, ledge, positive dry contact or client movement admission
  is supplied by this change.

Native reference uses native drawn_block/onPos, attribute sprint,
fluids/current, splash, Living travel/restitution/emission/inside and
pose-fit with the pinned Network transition decisions. Java enters
actual existing loaded PlayerCommand, held physical Anvil water/floor
edits and the complete source ownership. 108/108 native/Java complete
rows byte-identical SHA-256:

`345f9a1cdbbd464198a4b624070cb723a66dde888f685be2b0b4f5032e0874f3`

108 physical cold body states; 84 active sprint turns / 26 swimming
poses; 24 active dry-to-wet entries (eight drawn entry cuts with the
private cursor checked after SPLASH), ten active wet exits with the
previous wet particle suppression, eight genuine short-to-standing
exits, 24 SPLASH, 24 swim sounds, two wet STEP and four dry STEP,
24 dry exit turns including 12 air recoveries, 216 temporary/snap views,
60 UNKNOWN issue/expiry receipts. Four earlier source histories remain
fenced via their focused controls; the new two genuine boundary
refusals cover lost private cursor after a positive dry sprint and
a physically obstructed standing box after a positive short swim.

This is exact only within the real existing held ordinary shape and
command/body history owners (including clear air and ordinary flat
support). Unsupported live client position/emission history, low
ceilings or unknown body fit, dry landing with unproved off-support
geometry, ledges/lateral or dynamic shapes, other fluids/equipment/
effects/drowning, active observers/receivers, sprint melee/slowing,
loading/unheld or arbitrary foreign authority and plugin action notices
are not enabled. No admission, authentication or packet acceptance
rule changes.
