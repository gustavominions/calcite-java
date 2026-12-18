# Merchant offers and payment preview, protocol 779

`PlayMerchantPackets` implements the clientbound merchant-offers packet
(54) and the serverbound select-trade packet (52). Offers preserve order, both
optional payment costs, the product, stock, usage, experience, special price,
binary32 multiplier and demand. The footer carries the container ID, merchant
level and experience, progress, and restocking display flags. The original
producer suppresses a completely empty list, and sets both display flags for
villagers but neither for wandering traders. An empty offer packet may still
be encoded and decoded directly. A signed request identifies an offer candidate
and is never authorization to trade.

The supported stock projection reads a component-free price predicate and
result stack. Rich predicates, result patches, invalid item/count pairs and
noncanonical stock flags are rejected rather than partially accepted. Prices
are a pure display calculation on owner-supplied item maxima, for finite and
non-overflowing inputs. The result preview uses the pinned selection rule:
a strictly positive valid index is exclusive and otherwise it scans in order,
normalizes a single payment in slot two, can try swapped payments, and respects
price, second cost and out-of-stock offers. A matched exhausted offer can
remain the active index without producing an item.

This does not open a live merchant menu, accept real player operations, move
inventory, take a result, issue XP, update stock, modify prices/restock state,
authorize merchants or change default listeners. The existing native fixture
runs select-trade on a disposable empty menu only, along with isolated
`update_sell` cases containing payment data.

## Verification

The pinned Calx source
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` supplies `SentOffers.of`,
its real packet encoders, `select_trade` and `update_sell`. The fixture uses
an authored five-offer catalog with real stock item IDs.

Copy `tools/reference/merchant_wire_fixture.calx` into `src/` in a detached
pinned original checkout and run:

```sh
calx build --release src/merchant_wire_fixture.calx -o /tmp/merchant-wire
/tmp/merchant-wire > /tmp/merchant-wire-779.txt
```

The captured text SHA-256 is
`209759f8659270f111809dddf3a69630e230de65c883f971cafcb96365795054`.
Run `./build.sh test` from the Java project. Both Java and the official
26.4.1 codecs reproduce three offer packets and four selection packets
exactly. The vanilla check also binds real item defaults from the local
official bundle, checks all five stock prices, and runs a real vanilla
`MerchantContainer` on sixteen recorded cases using a local no-op merchant.
It does not run a server, take a trade or sign in. To reproduce:

```sh
python3 tools/check-vanilla-merchant-wire.py --bundle /path/to/official-server.jar --jdk25 /path/to/jdk-25
```

For a JRE, additionally pass `--ecj /path/to/ecj.jar`. No official bundle or
generated Mojang asset is included in this overlay.
