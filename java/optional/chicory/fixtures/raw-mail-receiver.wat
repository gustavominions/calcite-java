;; MIT fixture: callback-generated mail and raw shared budget overrun rollback.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "message_send" (func $self (param i64 i32 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $turn (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $cx i64) (result i32)
    local.get $cx i32.const 39 i32.const 1 i32.const 64 call $on)
  (func (export "calcite_v1_on_call") (param $cx i64) (param $kind i32)
        (param $ch i64) (param $len i32) (result i32)
    local.get $kind i32.const 3 i32.eq if
      local.get $ch i64.const 9999 i64.eq if unreachable end ;; rollback control must never arrive
      i32.const 0 local.get $ch i64.store
      local.get $cx i32.const 8 local.get $len call $input local.get $len i32.ne if unreachable end
      local.get $cx i32.const 0 local.get $len i32.const 8 i32.add call $output return
    end
    global.get $turn i32.const 1 i32.add global.set $turn
    global.get $turn i32.const 2 i32.eq if
      local.get $cx i32.const 0 i64.const 0 i32.const 9999 i32.const 0 i32.const 0 i32.const 0 call $self if unreachable end
    end
    i32.const 0))
