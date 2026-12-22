(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $granted (param i64 i32) (result i32)))
  (import "calcite_v1" "world_border" (func $border (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "world_set_pvp" (func $pvp (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "world_set_spawning" (func $spawns (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "world_set_difficulty" (func $difficulty (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "world_set_time" (func $time (param i64 i64 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $calls (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 39 i32.const 1 i32.const 0 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $w i64)
    i64.const 0x0300000100000001 local.set $w
    local.get $c i32.const 2 call $granted i32.eqz if
      local.get $c local.get $w i32.const 0 call $pvp i32.const -7 i32.ne if unreachable end
      local.get $c local.get $w i32.const 0 call $spawns i32.const -7 i32.ne if unreachable end
      local.get $c local.get $w i32.const 1 call $difficulty i32.const -7 i32.ne if unreachable end
      local.get $c local.get $w i32.const 0 call $time i32.const -7 i32.ne if unreachable end
      i32.const 0 return
    end
    local.get $c local.get $w i32.const 2 call $spawns i32.const -1 i32.ne if unreachable end
    local.get $c i64.const 0x0300000100000002 i32.const 1 call $pvp i32.const -3 i32.ne if unreachable end
    local.get $c i64.const 0x0100000100000001 i32.const 1 call $pvp i32.const -2 i32.ne if unreachable end
    local.get $c local.get $w i32.const 0 call $pvp if unreachable end
    local.get $c local.get $w i32.const 1 call $spawns if unreachable end
    local.get $c local.get $w i32.const -1 call $difficulty i32.const -1 i32.ne if unreachable end
    local.get $c local.get $w i32.const 4 call $difficulty i32.const -1 i32.ne if unreachable end
    local.get $c local.get $w i32.const 1 call $difficulty if unreachable end
    local.get $c local.get $w i32.const 2 call $difficulty if unreachable end
    local.get $c local.get $w i32.const -1 call $time i32.const -1 i32.ne if unreachable end
    local.get $c i64.const 0x0300000100000000 i32.const 0 call $time i32.const -4 i32.ne if unreachable end
    local.get $c local.get $w i32.const 0 call $time if unreachable end
    local.get $c local.get $w i32.const 2147483647 call $time if unreachable end
    local.get $c local.get $w i32.const 16 i32.const 40 call $border i32.const 40 i32.ne if unreachable end
    i32.const 16 f64.load f64.const 13 f64.ne if unreachable end
    i32.const 24 f64.load f64.const -8 f64.ne if unreachable end
    global.get $calls i32.const 1 i32.add global.set $calls
    global.get $calls i32.const 1 i32.eq if i32.const -1 return end
    i32.const 0))
