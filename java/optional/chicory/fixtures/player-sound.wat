(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "id_resolve" (func $resolve (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "world_play_sound" (func $world (param i64 i64 i64 i32 i32 f32 f32) (result i32)))
  (import "calcite_v1" "player_play_sound" (func $player (param i64 i64 i64 i32 i32 f32 f32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "minecraft:entity.cat.ambient")
  (global $n (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 8 i32.const 1 i32.const 64 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $s i64) (local $w i64) (local $p i64)
    i64.const 0x0100000100000001 local.set $p
    i64.const 0x0300000100000000 local.set $w
    local.get $c i32.const 7 i32.const 0 i32.const 28 i32.const 32 call $resolve if unreachable end
    i32.const 32 i64.load local.set $s
    i32.const 80 f64.const -0.1875 f64.store
    i32.const 88 f64.const 64.25 f64.store
    i32.const 96 f64.const 2.5 f64.store
    local.get $c local.get $w i64.const 0x0600000900000000 i32.const 80 i32.const 24 f32.const 2 f32.const 1 call $world
    i32.const -2 i32.ne if unreachable end
    local.get $c i64.const 0x0100000100000002 local.get $s i32.const 80 i32.const 24 f32.const 1 f32.const 1 call $player
    i32.const -11 i32.ne if unreachable end
    local.get $c i64.const 0x0100000100000009 local.get $s i32.const 80 i32.const 24 f32.const 1 f32.const 1 call $player
    i32.const -3 i32.ne if unreachable end
    local.get $c i64.const 0x0300000100000001 local.get $s i32.const 80 i32.const 24 f32.const 2 f32.const 1 call $world
    i32.const -11 i32.ne if unreachable end
    local.get $c local.get $w local.get $s i32.const 80 i32.const 24 f32.const inf f32.const 1 call $world
    i32.const -1 i32.ne if unreachable end
    local.get $c local.get $p local.get $s i32.const 80 i32.const 24 f32.const 0 f32.const -1 call $player
    i32.const -1 i32.ne if unreachable end
    local.get $c local.get $p local.get $s i32.const 80 i32.const 24 f32.const 0 f32.const 0.5 call $player if unreachable end
    local.get $c local.get $w local.get $s i32.const 80 i32.const 24 f32.const 2 f32.const 1.25 call $world if unreachable end
    global.get $n i32.const 1 i32.add global.set $n
    global.get $n i32.const 2 i32.eq if i32.const -1 return end
    i32.const 0))
