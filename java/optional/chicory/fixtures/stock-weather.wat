(module
 (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
 (import "calcite_v1" "world_by_name" (func $world (param i64 i32 i32 i32) (result i32)))
 (import "calcite_v1" "world_state" (func $state (param i64 i64 i32 i32) (result i32)))
 (import "calcite_v1" "world_set_weather" (func $weather (param i64 i64 i32 i32) (result i32)))
 (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
 (import "calcite_v1" "event_set_field" (func $set (param i64 i32 i32 i32 i32) (result i32)))
 (import "calcite_v1" "log" (func $log (param i64 i32 i32 i32) (result i32)))
 (memory (export "memory") 1 1)
 (global $calls (mut i32) (i32.const 0))
 (global $events (mut i32) (i32.const 0))
 (data (i32.const 256) "minecraft:overworld")
 (data (i32.const 288) "minecraft:the_nether")
 (data (i32.const 320) "thundering")
 (data (i32.const 336) "\01\00")
 (data (i32.const 352) "weather-cancelled")
 (data (i32.const 384) "weather-edited")
 (data (i32.const 416) "weather-committed")
 (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65559)
 (func (export "calcite_v1_on_load") (param $c i64) (result i32)
   local.get $c i32.const 38 i32.const 1 i32.const 0 call $listen if unreachable end
   local.get $c i32.const 39 i32.const 1 i32.const 8 call $listen)
 (func $stateflags (param $c i64) (param $w i64) (result i32)
   local.get $c local.get $w i32.const 64 i32.const 48 call $state i32.const 48 i32.ne if unreachable end
   i32.const 100 i32.load i32.const 3 i32.and)
 (func (export "calcite_v1_on_call") (param $c i64) (param $kind i32) (param $target i64) (param $len i32) (result i32)
   (local $w i64) (local $n i64)
   local.get $target i64.const 38 i64.eq if
      global.get $events i32.const 1 i32.add global.set $events
      global.get $events i32.const 1 i32.eq if
         local.get $c i32.const 1 call $cancel if unreachable end
         local.get $c i32.const 2 i32.const 352 i32.const 17 call $log drop
      else
         local.get $c i32.const 320 i32.const 10 i32.const 336 i32.const 2 call $set if unreachable end
         local.get $c i32.const 2 i32.const 384 i32.const 14 call $log drop
      end
      i32.const 0 return
   end
   local.get $c i32.const 256 i32.const 19 i32.const 32 call $world if unreachable end
   i32.const 32 i64.load local.set $w
   local.get $c i32.const 288 i32.const 20 i32.const 40 call $world if unreachable end
   i32.const 40 i64.load local.set $n
   global.get $calls i32.const 1 i32.add global.set $calls
   global.get $calls i32.const 1 i32.eq if
      local.get $c local.get $w i32.const 2 i32.const 1200 call $weather if unreachable end
      local.get $c local.get $w call $stateflags i32.const 3 i32.ne if unreachable end
      i32.const -1 return
   end
   global.get $calls i32.const 2 i32.eq if
      local.get $c local.get $w call $stateflags if unreachable end
      local.get $c local.get $n i32.const 1 i32.const 1200 call $weather i32.const -4 i32.ne if unreachable end
      local.get $c local.get $w i32.const 3 i32.const 1200 call $weather i32.const -1 i32.ne if unreachable end
      local.get $c local.get $w i32.const 1 i32.const 1200 call $weather if unreachable end
      local.get $c local.get $w call $stateflags i32.const 1 i32.ne if unreachable end
   end
   global.get $calls i32.const 3 i32.eq if
      local.get $c local.get $w call $stateflags if unreachable end
      local.get $c local.get $w i32.const 2 i32.const 1200 call $weather if unreachable end
      local.get $c local.get $w call $stateflags i32.const 3 i32.ne if unreachable end
   end
   global.get $calls i32.const 4 i32.eq if
      local.get $c local.get $w call $stateflags i32.const 1 i32.ne if unreachable end
      local.get $c i32.const 2 i32.const 416 i32.const 17 call $log drop
   end
   i32.const 0)
 (func (export "calcite_v1_on_unload") (param i64) (result i32) i32.const 0))
