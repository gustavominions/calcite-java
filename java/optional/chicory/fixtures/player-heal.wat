(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $cap (param i64 i32) (result i32)))
  (import "calcite_v1" "player_heal" (func $heal (param i64 i64 f32) (result i32)))
  (import "calcite_v1" "player_send" (func $send (param i64 i64 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "\08\00\02ok")
  (global $n (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 8 i32.const 1 i32.const 24 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $p i64)
    i64.const 0x0100000100000001 local.set $p
    local.get $c i32.const 2 call $cap if
      local.get $c local.get $p f32.const nan call $heal i32.const -1 i32.ne if unreachable end
      local.get $c local.get $p f32.const -1 call $heal i32.const -1 i32.ne if unreachable end
      local.get $c i64.const 0x0100000100000002 f32.const 1 call $heal i32.const -11 i32.ne if unreachable end
      local.get $c i64.const 0x010000010000000a f32.const 1 call $heal i32.const -3 i32.ne if unreachable end
      local.get $c i64.const 0x0100000100000003 f32.const 1 call $heal i32.const -4 i32.ne if unreachable end
      global.get $n i32.const 1 i32.add global.set $n
      global.get $n i32.const 1 i32.eq if
        local.get $c local.get $p f32.const 1.25 call $heal if unreachable end
      else
        local.get $c local.get $p f32.const 100 call $heal if unreachable end
        global.get $n i32.const 2 i32.eq if i32.const -1 return end
      end
    else
      local.get $c local.get $p f32.const 12 call $heal i32.const -7 i32.ne if unreachable end
    end
    local.get $c local.get $p i32.const 0 i32.const 5 i32.const 0 call $send))
