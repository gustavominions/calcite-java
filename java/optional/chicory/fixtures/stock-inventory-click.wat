(module
  (import "calcite_v1" "event_subscribe" (func $sub (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_size" (func $size (param i64 i64) (result i32)))
  (import "calcite_v1" "inventory_get" (func $get (param i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_set" (func $set (param i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $n (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 19 i32.const 1 i32.const 80 call $sub)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32 i64 i32) (result i32)
    (local $snap i64)
    i64.const 0x0580000000000001 global.get $n i64.extend_i32_u i64.add local.set $snap
    local.get $ctx i32.const 0 i32.const 1024 call $input i32.const 0 i32.le_s if unreachable end
    local.get $ctx local.get $snap call $size i32.const 46 i32.ne if unreachable end
    local.get $ctx local.get $snap i32.const 37 i32.const 2048 i32.const 1024 call $get i32.const 0 i32.le_s if unreachable end
    local.get $ctx local.get $snap i32.const 0 i32.const 2048 i32.const 1024 call $get if unreachable end
    local.get $ctx local.get $snap i32.const 37 i32.const 0 i32.const 0 call $set i32.const -10 i32.ne if unreachable end
    local.get $ctx i32.const 1 call $cancel if unreachable end
    global.get $n i32.const 1 i32.add global.set $n
    global.get $n i32.const 2 i32.eq if i32.const -1 return end
    i32.const 0))
