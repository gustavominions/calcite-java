# live known-only locate structure

CAL-3075 (#1749). The direct stock operator command now reaches the
actual ordinary cohort's locate owner for `minecraft:fortress` and
`minecraft:bastion_remnant` in the stock Nether, **only when every
candidate inspected by both native searches is already held or retained
in that level**. It never performs a synchronous region read on behalf
of this command, takes a new ticket, or reports a guess or negative
search result. A missing candidate, disabled structures, protected seed,
modified world packs, another dimension/structure, tags, or a nested
execute/function request remains unsupported.

The real OnlineServer observer uses the existing operator level and
expired-after-command access. The access checks the exact direct command
and still-current peer UUID/entity/dimension/position, and obtains the
current operator level again. Preprocessing and plugin command ownership
remain in front of the observer. No new permission is introduced.
Authenticated command validation can now resolve the two actual verified
structure names supplied by that owner; the normal signature/span
validation remains unchanged. The full locate command tree is not
advertised, because the other vanilla locate routes are still absent.

The initial answer is in-time when this bounded no-read proof already
exists, returned only to the original command peer through ordinary
command reply handling (including chat visibility and command-feedback).
Its second, zero-read map receipt is consumed at the actual post-peer
cohort boundary. Such a receipt has no world changes to apply if a holder
generation changes after the answer. A stale unanswered receipt or one
with observations still to apply is still refused. This is the
current Java peer-turn ordering, not evidence that the whole native
packet/world phase has been ported.

**Recording and whole-server replay remain inactive for this direct
path.** There is an explicit recording guard when opening/accessing the
owner, and no temporary unrecordable successful command is introduced.
The general replay driver tag-80 guard is unchanged. The next work still
needs asynchronous search admission, its real ordered reads of unseen
STRUCTURE_STARTS columns, other structures/biomes/POIs/contexts,
cross-dimension fallback, authentic late source presentation and complete
packet-phase ordering.

## evidence

The pinned native Component witness
`java/tools/reference/locate_command_component.calx` emits
`show_located`'s network NBT for fortress from (415,64,415) to
(304,0,480), distance 128; the Java component bytes match exactly,
including the nested numeric/text arguments, green brackets,
`suggest_command` and hover content. It compiles in a small native
source tree (chat/java/json/math/nbt/registry/resources/hash modules),
not a native server build. StockLocateCommandComponentTest tests levels
0–4, verified names, and tag/nested/extra refusal.

StockKnownLocateTcpTest opens the actual stock OnlineWorldFactory and
PreparedCohortService on a private saved stock Nether with held
fortress start. Two encrypted protocol-779 clients use the local test
verifier, with the real authenticated chat command routing enabled and
an ephemeral test authority. The operator's direct request succeeds;
the other player receives no such result and cannot invoke the command;
unsupported bastion/nested context is refused, preprocessing can
cancel the command and an additional command after the deferred map
receipt succeeds. This is real local TCP and parser routing without
external authentication, not a signed-message or full official-client
acceptance claim. The earlier unauthenticated-chat-path encrypted
fixture passed too. StockKnownLocateOwnerTest also directly observes
the no-disk refusal before raw scans are retained, success after their
acceptance, exactly one deferred read receipt then none, and explicit
recording admission refusal.
