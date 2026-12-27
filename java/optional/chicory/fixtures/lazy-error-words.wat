;; Trusted native CAL-2904 status-word witness through existing admitted imports.
(module
  (import "calcite_v1" "player_set_game_mode" (func (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "log" (func (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "last_error" (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "take_result" (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func (param i64 i32 i32) (result i32)))
  (memory (export "memory") 2 2)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param i64) (result i32) i32.const 0)
  (func (export "calcite_v1_on_call") (param i64 i32 i64 i32) (result i32)
    (local i32)
    ;; Every nonempty scenario first observes an already-gated refusal.
    local.get 2 i64.eqz i32.eqz
    if
      local.get 0 i64.const 0 i32.const 1 call 0 drop
    end
    ;; A valid, successful import leaves an earlier refusal intact.
    local.get 0 i32.const 2 i32.const 0 i32.const 0 call 1 drop
    ;; One call's new generic failure replaces the earlier one.
    local.get 2 i64.const 2 i64.eq
    if
      local.get 0 i32.const 2 i32.const 0 i32.const 70000 call 1 drop
      local.get 0 i32.const 2 i32.const 0 i32.const 0 call 1 drop
    end
    ;; Stale context is refused before the core; current words don't change.
    local.get 2 i64.const 3 i64.eq
    if
      i64.const 0 i32.const 2 i32.const 0 i32.const 0 call 1 drop
    end
    ;; An oversized previous read has its own retained bytes after a new failure.
    local.get 2 i64.const 4 i64.eq
    if
      local.get 0 i32.const 0 i32.const 0 call 2 drop
      local.get 0 i32.const 2 i32.const 0 i32.const 70000 call 1 drop
      local.get 0 i32.const 0 i32.const 256 call 3 local.set 4
      local.get 0 i32.const 0 local.get 4 call 4 return
    end
    ;; A failed last_error is itself the last failed call.
    local.get 2 i64.const 5 i64.eq
    if
      local.get 0 i32.const -1 i32.const 256 call 2 drop
    end
    local.get 0 i32.const 0 i32.const 256 call 2 local.set 4
    local.get 0 i32.const 0 local.get 4 call 4))
