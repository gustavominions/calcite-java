# Original-host check: scoped event subscription

Copy `event_registration_reference.calx` to `src/` of a disposable [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80) checkout. With Calx `v0.1.0-nightly.202612162121`:

```sh
calx build --release src/event_registration_reference.calx -o event-registration-reference
./event-registration-reference
```

The reference uses the original ABI dispatcher, HostBox, ServiceHost and effect collector. It checks load/region and capability order, invalid arguments, handle bytes, duplicate charging, built-in masks, live custom ownership, rollback and the registration quota. Java's `CalciteV1EventRegistrationTest` replays those cases and tests the pure join/quit routing order derived from the original loader's priority loop and ascending load positions. It does not execute real lifecycle handlers, test loader file discovery, open listeners, or publish subscriptions.
