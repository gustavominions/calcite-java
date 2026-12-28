;; MIT local ABI1.1 resident mailbox witness.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "message_send" (func $post (param i64 i32 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "entity_snapshot" (func $snapshot (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "entity_nbt_read" (func $nbt (param i64 i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $calls (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $cx i64) (result i32)
    local.get $cx i32.const 13 i32.const 1 i32.const 16 call $on)
  (func (export "calcite_v1_on_call") (param $cx i64) (param $kind i32)
        (param $ch i64) (param $len i32) (result i32)
    (local $raw i64)
    (local $n i32)
    local.get $kind i32.const 3 i32.eq if
      local.get $cx i32.const 0 i32.const 8 call $input i32.const 8 i32.ne if unreachable end
      i32.const 0 i64.load local.set $raw
      local.get $cx local.get $raw i32.const 32 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
      local.get $cx local.get $raw i32.const 128 i32.const 4096 call $nbt local.tee $n i32.const 0 i32.le_s if unreachable end
      local.get $cx i32.const 32 local.get $n i32.const 96 i32.add call $output return
    end
    ;; Wrong kind, nonexistent resident and player-entity handle must be refused.
    local.get $cx i32.const 2 i64.const 0x0100000100000001 i32.const 0 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -2 i32.ne if unreachable end
    local.get $cx i32.const 2 i64.const 0x020000018000ffff i32.const 0 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -3 i32.ne if unreachable end
    local.get $cx i32.const 2 i64.const 0x0200000100000001 i32.const 0 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -4 i32.ne if unreachable end
    global.get $calls i32.const 1 i32.add global.set $calls
    global.get $calls i32.const 4 i32.eq
    if (result i64) i64.const 0x0200000180000003 else i64.const 0x0200000180000001 end
    local.set $raw
    i32.const 0 local.get $raw i64.store
    local.get $cx i32.const 2 local.get $raw i32.const 11 i32.const 0 i32.const 8 i32.const 0 call $post if unreachable end
    local.get $raw i64.const 1 i64.add local.set $raw
    i32.const 0 local.get $raw i64.store
    local.get $cx i32.const 2 local.get $raw i32.const 12 i32.const 0 i32.const 8 i32.const 0 call $post if unreachable end
    global.get $calls i32.const 2 i32.eq if i32.const -1 return end
    i32.const 0))
