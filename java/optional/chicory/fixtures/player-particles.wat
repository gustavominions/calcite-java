(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "id_resolve" (func $resolve (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "player_particles" (func $emit (param i64 i64 i64 i32 i32 i32 i32 i32 f32) (result i32)))
  (import "calcite_v1" "world_particles" (func $world (param i64 i64 i64 i32 i32 i32 i32 i32 f32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "minecraft:flameminecraft:dust")
  (global $sequence (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 8 i32.const 1 i32.const 152 call $listen)
  (func $show (param $ctx i64) (param $who i64) (param $type i64) (param $count i32) (param $speed f32) (result i32)
    local.get $ctx local.get $who local.get $type i32.const 64 i32.const 24 i32.const 96 i32.const 24
    local.get $count local.get $speed call $emit)
  (func $near (param $ctx i64) (param $w i64) (param $type i64) (result i32)
    local.get $ctx local.get $w local.get $type i32.const 64 i32.const 24 i32.const 96 i32.const 24
    i32.const 0 f32.const 0.75 call $world)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32) (param $target i64) (param $len i32) (result i32)
    (local $who i64) (local $type i64)
    i64.const 0x0100000100000001 local.set $who
    local.get $ctx i32.const 8 i32.const 0 i32.const 15 i32.const 160 call $resolve if i32.const -1 return end
    local.get $ctx i32.const 8 i32.const 15 i32.const 14 i32.const 168 call $resolve if i32.const -1 return end
    i32.const 160 i64.load local.set $type
    ;; The target is well outside 32 blocks, valid for the directed legacy call.
    i32.const 64 f64.const 1024.75 f64.store
    i32.const 72 f64.const -11.25 f64.store
    i32.const 80 f64.const 8.125 f64.store
    i32.const 96 f64.const -0.25 f64.store
    i32.const 104 f64.const 0.5 f64.store
    i32.const 112 f64.const 1.5 f64.store
    local.get $ctx local.get $who i32.const 168 i64.load i32.const 1 f32.const 1 call $show i32.const -4 i32.ne
    if i32.const -1 return end
    local.get $ctx i64.const 0x0100000100000009 local.get $type i32.const 1 f32.const 1 call $show i32.const -3 i32.ne
    if i32.const -1 return end
    local.get $ctx i64.const 0x0100000100000002 local.get $type i32.const 1 f32.const 1 call $show i32.const -11 i32.ne
    if i32.const -1 return end
    local.get $ctx local.get $who local.get $type i32.const -1 f32.const 1 call $show i32.const -1 i32.ne
    if i32.const -1 return end
    local.get $ctx local.get $who local.get $type i32.const 1 f32.const nan call $show i32.const -1 i32.ne
    if i32.const -1 return end
    local.get $ctx local.get $who local.get $type i32.const 0 f32.const 0.75 call $show if i32.const -1 return end
    local.get $ctx i64.const 0x0300000100000008 local.get $type call $near i32.const -3 i32.ne if i32.const -1 return end
    local.get $ctx i64.const 0x0300000100000001 local.get $type call $near i32.const -11 i32.ne if i32.const -1 return end
    local.get $ctx i64.const 0x0300000100000000 i32.const 168 i64.load call $near i32.const -4 i32.ne if i32.const -1 return end
    local.get $ctx i64.const 0x0300000100000000 local.get $type call $near if i32.const -1 return end
    global.get $sequence i32.const 1 i32.add global.set $sequence
    global.get $sequence i32.const 2 i32.eq
    if i32.const -1 return end
    i32.const 0))
