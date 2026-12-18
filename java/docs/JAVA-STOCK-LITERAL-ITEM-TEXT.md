# Stock literal item labels and lore

The existing opt-in stock items v1 probe adds bounded literal text for custom_name (official network ID 6) and lore (ID 11). The 26.4.1 official registry fixture confirms all stock prototypes have empty lore and no custom name. Literal label and lore lines use their real unnamed NBT string representation on the wire; lore is a VarInt count followed by those line values. The saved lore is an ordered NBT string list and its prediction hash preserves the line order.

The initial detached view supports a plain string or a record with only its text field. Each literal has at most 128 UTF-16 units, no control characters or unpaired surrogates, and each lore list has at most 16 lines. A larger or styled value, translations, decorations, events and commands are unsupported, never ignored to produce a stripped accepted item. No capability enables opening a URL, sending a message, running a command or taking an inventory action. The previous projection and creative codecs still refuse these newly authored patches.

StockLiteralItemTextTest independently authors six stacks and verifies exact local official wire bytes, saved NBT and HashOps prediction hashes. It also checks finite limits, style/translation/hover rejection and the prior literal view’s sibling refusal and unchanged old capabilities. The synthetic source tools/StockLiteralItemTextVectors.java uses the pinned official server implementation and its bundled libraries plus calcite.rig.vanilla.RegistriesProbe. Supply output paths for the item registry and fixture TSV. This starts no game server and contains only literal local sample strings.

The initial literal projection matched 324/1,155 sealed cases against both original Calcite and published vanilla, ten more than the display profile projection. The other 831 are unimplemented, without mismatches or errors. No default oracle support, game listener, approval path or sealed fixture data changes.

## Flat literal names

The detached items probe also accepts a nonempty flat name sequence or
a plain text record with literal siblings. It preserves sibling order,
including empty strings. One literal still
writes as a string; siblings write as the original `text`/`extra` NBT
record and participate in its HashOps hash. An explicit empty `extra`
is not the same as omitting it. The same plain reader reports original
ordered diagnostics for known malformed name and lore shapes, including
lists where only some entries read. Nested sequences, composed lore,
styles, translations, and interactive components remain unsupported.
The ordinary saved and former stock/creative codecs remain unchanged.

`StockLiteralSequenceTest` checks 33 generated local original cases.
Run `tools/reference/build-stock-literal-sequence-vectors.py` with the
pinned checkout, release adapter and receipt as arguments to reproduce
the TSV. The full detached items replay now matches **379/1,155** against
each verified reference, up from 353; 776 remain unimplemented, with no
errors or mismatches.
