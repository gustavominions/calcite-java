;; MIT fixture: 700 explicitly granted sends on the first ordinary global tick.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "message_send_plugin" (func $send (param i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 32) "receiver")
  (global $sent (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $cx i64) (result i32)
    local.get $cx i32.const 39 i32.const 1 i32.const 64 call $on)
  (func (export "calcite_v1_on_call") (param $cx i64) (param i32 i64 i32) (result i32)
    (local $i i32)
    global.get $sent i32.eqz if
      loop $batch
        i32.const 0 local.get $i i32.store
        local.get $cx i32.const 32 i32.const 8 local.get $i i32.const 0 i32.const 4 call $send if unreachable end
        local.get $i i32.const 1 i32.add local.tee $i i32.const 700 i32.lt_u br_if $batch
      end
      i32.const 1 global.set $sent
    end
    i32.const 0))
