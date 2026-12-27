;; Trusted local regression: a rejected ordinary log call, retained words,
;; a negative callback return, and an engine trap. No world/side-effect imports.
(module
  (import "calcite_v1" "log" (func $log (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "last_error" (func $error (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $out (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 512) "trap-ready")
  (global $count (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 32 i32.const 128 call $error
    if unreachable end
    local.get $ctx i32.const 39 i32.const 1 i32.const 256 call $on)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32)
        (param $target i64) (param $length i32) (result i32)
    (local $n i32)
    ;; Every invocation starts without an error.
    local.get $ctx i32.const 32 i32.const 128 call $error
    if unreachable end
    ;; Invalid level is an ordinary ABI refusal, not a memory error.
    local.get $ctx i32.const 5 i32.const 0 i32.const 0 call $log
    i32.const -1 i32.ne if unreachable end
    ;; A valid empty log and an unrelated stale token leave the words intact.
    local.get $ctx i32.const 2 i32.const 0 i32.const 0 call $log
    if unreachable end
    i64.const 0 i32.const 2 i32.const 0 i32.const 0 call $log
    i32.const -8 i32.ne if unreachable end
    ;; Return the exact words copied by the linked real host import.
    local.get $ctx i32.const 32 i32.const 128 call $error local.set $n
    local.get $ctx i32.const 32 local.get $n call $out
    if unreachable end
    global.get $count i32.const 1 i32.add global.set $count
    global.get $count i32.const 1 i32.eq if i32.const 0 return end
    global.get $count i32.const 2 i32.eq if i32.const -1 return end
    ;; Prove every preceding check completed before the deliberate engine stop.
    local.get $ctx i32.const 2 i32.const 512 i32.const 10 call $log
    if unreachable end
    ;; A real interpreter stop, not a fake Java backend exception or fuel policy change.
    unreachable))
