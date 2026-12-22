(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $cap (param i64 i32) (result i32)))
  (import "calcite_v1" "player_entity" (func $entity (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "entity_set_velocity" (func $velocity (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "player_send" (func $send (param i64 i64 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 56) "\08\00\02ok")
  (global $n (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 8 i32.const 1 i32.const 48 call $listen)
  (func $set (param $c i64) (param $e i64) (param $x f64) (param $y f64) (param $z f64) (result i32)
    i32.const 8 local.get $x f64.store
    i32.const 16 local.get $y f64.store
    i32.const 24 local.get $z f64.store
    local.get $c local.get $e i32.const 8 i32.const 24 call $velocity)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $p i64) (local $e i64)
    i64.const 0x0100000100000001 local.set $p
    local.get $c local.get $p i32.const 0 call $entity if unreachable end
    i32.const 0 i64.load local.set $e
    local.get $c i32.const 2 call $cap if
      local.get $c local.get $e f64.const nan f64.const 2 f64.const 3 call $set i32.const -1 i32.ne if unreachable end
      local.get $c local.get $e f64.const 0 f64.const inf f64.const 0 call $set i32.const -1 i32.ne if unreachable end
      local.get $c local.get $e f64.const 0 f64.const 0 f64.const -10.00000001 call $set i32.const -1 i32.ne if unreachable end
      local.get $c i64.const 0x0200000100000002 f64.const 1 f64.const 1 f64.const 1 call $set i32.const -11 i32.ne if unreachable end
      local.get $c i64.const 0x02000001000000ab f64.const 1 f64.const 1 f64.const 1 call $set i32.const -3 i32.ne if unreachable end
      local.get $c i64.const 0x0200000180000042 f64.const 1 f64.const 1 f64.const 1 call $set i32.const -4 i32.ne if unreachable end
      local.get $c local.get $p f64.const 1 f64.const 1 f64.const 1 call $set i32.const -2 i32.ne if unreachable end
      global.get $n i32.const 1 i32.add global.set $n
      global.get $n i32.const 1 i32.eq if
        local.get $c local.get $e f64.const 10 f64.const -10 f64.const 0.125 call $set if unreachable end
      else
        local.get $c local.get $e f64.const 0 f64.const 0 f64.const 0 call $set if unreachable end
        global.get $n i32.const 2 i32.eq if i32.const -1 return end
      end
    else
      local.get $c local.get $e f64.const 1 f64.const 1 f64.const 1 call $set i32.const -7 i32.ne if unreachable end
    end
    local.get $c local.get $p i32.const 56 i32.const 5 i32.const 0 call $send))
