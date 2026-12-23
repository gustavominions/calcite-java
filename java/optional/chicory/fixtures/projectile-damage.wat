(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $cap (param i64 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (import "calcite_v1" "event_cancelled" (func $cancelled (param i64) (result i32)))
  (import "calcite_v1" "event_set_field" (func $set (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "entity_snapshot" (func $snapshot (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "entity_nbt_read" (func $nbt (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "data_write" (func $write (param i64 i32 i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $turn (mut i32) (i32.const 0))
  (data (i32.const 32) "amountknockback")
  (data (i32.const 64) "\05\40\00\00\00\06\3f\c0\00\00\00\00\00\00")
  (data (i32.const 128) "fs")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 25
    local.get $ctx i32.const 5 call $cap if (result i32) i32.const 3 else i32.const 1 end
    i32.const 0 call $on)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32 i64 i32) (result i32)
    (local $i i32) (local $n i32) (local $victim i64) (local $attacker i64)
    global.get $turn local.tee $i i32.const 2 i32.ge_u if unreachable end
    local.get $i i32.const 1 i32.add global.set $turn
    local.get $i i32.eqz if
      i64.const 0x0200000180000001 local.set $victim
      i64.const 0x0200000180000002 local.set $attacker
      local.get $ctx local.get $attacker i32.const 512 i32.const 1024 call $nbt i32.const 8 i32.lt_s if unreachable end
    else i64.const 0x0200000180000003 local.set $victim i64.const 0x0200000100000001 local.set $attacker end
    local.get $ctx local.get $victim i32.const 256 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
    i32.const 344 f32.load f32.const 10 f32.ne if unreachable end
    local.get $ctx local.get $attacker i32.const 352 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
    local.get $ctx local.get $victim i32.const 512 i32.const 1024 call $nbt i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i32.const 4096 i32.const 1024 call $input local.set $n
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 128 local.get $i i32.add i32.const 1
      i32.const 4096 local.get $n call $write if unreachable end
    local.get $ctx i32.const 5 call $cap if
      local.get $ctx call $cancelled local.get $i i32.eqz i32.ne if unreachable end
      local.get $ctx i32.const 32 i32.const 6 i32.const 64 i32.const 5 call $set i32.const -10 i32.ne if unreachable end
      i32.const 0 return
    end
    local.get $i i32.eqz if local.get $ctx i32.const 1 call $cancel return end
    local.get $ctx i32.const 32 i32.const 6 i32.const 64 i32.const 5 call $set if unreachable end
    local.get $ctx i32.const 38 i32.const 9 i32.const 69 i32.const 9 call $set))
