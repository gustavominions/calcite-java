# Existing fixed-score get return into stock storage store

Native #1788 b5778093ee09d079829d4fcfbd51837b30e50298 `src/test/storage_commands.calx::lent` includes:

```mcfunction
execute store result storage lent:box v int 1 run scoreboard players get #n five
execute if predicate lent:five run data modify storage lent:other kept set value 1
```

Native `ScoreboardAction.Get` obtains the existing holder/objective and returns the exact signed score i32 (including zero), rather than deriving a value from feedback. Missing objective/score is a command failure. `execute_run` calls the store callback with success/result (zero on failure) before reporting any un-forked failure; forked failures are quiet.

The existing score get read now has a typed outcome shared with its ordinary command reply. The existing level2–4 storage-store plan admits only an additional literal fake-holder scoreboard get (`#n` shape) with an already-open stock scoreboard owner. No selector, player lookup, wildcard, scoreboard writes, generic callback, new store target, command capability or permission change. The real OnlineServer player and function console execute callsites supply the already-open scoreboard. Read-only fixed get can return the exact value with command feedback disabled. The existing storage typed conversion, callback order, failure fences and durability are unchanged.

Actual owner witness, `StockSelectedLensExecuteOwnerTest`: exact native two-line function above (positionless at its existing level2) reads score5, stores it immediately, then direct selected predicate keeps 1. Signed -7, zero success vs missing, INT_MIN scaled double, missing objective feedback, silent fork and typed callback zero, 7 new scope/permission refusals. Direct ordinary score get packet equals the stored-command feedback packet byte-for-byte. The cumulative fixture has 17 exact command-storage and 7 scoreboard journal records, prior selected predicate/loot refusal and owner behavior, cold data/score read and physical nonmutation. The new test is a production Java owner run with the native fixture source, not a fresh executable-native oracle.

This closes that exact native function sequence only. The #1788 generic selector predicates, entity macro/function arguments, regional loan settlement/stamps and Java's deliberate durable failed-path rollback remain outside scope. No full revision parity claim.
