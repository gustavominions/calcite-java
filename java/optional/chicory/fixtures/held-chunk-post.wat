;; MIT fixture: only the existing FULL chunk permit, no load-chunk flag.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "chunk_at" (func $at (param i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "chunk_nbt_read" (func $nbt (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "scratch_read" (func $read (param i64 i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "scratch_free" (func $free (param i64 i64) (result i32)))
  (import "calcite_v1" "message_send" (func $post (param i64 i32 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $count (mut i32) (i32.const 0))
  (global $same (mut i64) (i64.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $cx i64) (result i32)
    local.get $cx i32.const 23 i32.const 1 i32.const 128 call $on)
  (func (export "calcite_v1_on_call") (param $cx i64) (param $kind i32)
        (param $ch i64) (param $len i32) (result i32)
    (local $h i64) (local $n i32)
    local.get $kind i32.const 3 i32.eq if
      local.get $cx i32.const 0 i32.const 8 call $input i32.const 8 i32.ne if unreachable end
      i32.const 0 i64.load global.get $same i64.ne if unreachable end
      local.get $cx global.get $same i32.const 16 call $nbt if unreachable end
      i32.const 16 i64.load local.set $h
      local.get $cx local.get $h i64.const 0 i32.const 32768 i32.const 256 i32.const 32768 call $read local.set $n
      local.get $n i32.const 3 i32.lt_s if unreachable end
      local.get $cx local.get $h call $free if unreachable end
      local.get $cx i32.const 256 local.get $n call $output return
    end
    local.get $cx i64.const 0x0300000100000000 i32.const -2 i32.const 3 i32.const 0 call $at if unreachable end
    i32.const 0 i64.load local.set $h
    global.get $same i64.eqz if local.get $h global.set $same else global.get $same local.get $h i64.ne if unreachable end end
    local.get $cx i32.const 3 i64.const 0x0300000100000000 i32.const 0 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -2 i32.ne if unreachable end
    local.get $cx i32.const 3 i64.const 0x040000010000ffff i32.const 0 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -3 i32.ne if unreachable end
    local.get $cx i32.const 3 local.get $h i32.const 0 i32.const 0 i32.const 0 i32.const 2 call $post i32.const -4 i32.ne if unreachable end
    global.get $count i32.const 1 i32.add global.set $count
    local.get $cx i32.const 3 local.get $h global.get $count i32.const 0 i32.const 8 i32.const 0 call $post if unreachable end
    global.get $count i32.const 2 i32.eq if i32.const -1 return end
    i32.const 0))
