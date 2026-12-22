;; Reads the real event frame and its temporary chunk, then commits an observation.
(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "chunk_nbt_read" (func $chunk (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "scratch_read" (func $read (param i64 i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "scratch_free" (func $free (param i64 i64) (result i32)))
  (import "calcite_v1" "data_write" (func $write (param i64 i32 i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $previous (mut i64) (i64.const 0))
  (global $count (mut i32) (i32.const 0))
  (data (i32.const 256) "seenbody")
  (data (i32.const 270) "\0a\01\00\01n\00\00")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 33 i32.const 1 i32.const 64 call $listen
    if i32.const -1 return end
    local.get $c i32.const 34 i32.const 1 i32.const 64 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param $kind i32)
        (param $target i64) (param $length i32) (result i32)
    (local $i i32) (local $end i32) (local $h i64) (local $bytes i32) (local $status i32)
    ;; Require alternating load/unload. Read the NBT long by its key, not compound order.
    local.get $target i32.wrap_i64 global.get $count i32.const 1 i32.and i32.const 33 i32.add i32.ne
    if i32.const -1 return end
    local.get $c i32.const 0 i32.const 128 call $input local.get $length i32.ne
    if i32.const -1 return end
    block $found loop $key
      local.get $i i32.const 16 i32.add local.get $length i32.gt_u if i32.const -1 return end
      local.get $i i32.load i32.const 0x63050004 i32.eq
      local.get $i i32.load offset=4 i32.const 0x6b6e7568 i32.eq i32.and br_if $found
      local.get $i i32.const 1 i32.add local.set $i br $key
    end end
    local.get $i i32.const 8 i32.add local.tee $i i32.const 8 i32.add local.set $end
    loop $long
      local.get $h i64.const 8 i64.shl local.get $i i64.load8_u i64.or local.set $h
      local.get $i i32.const 1 i32.add local.tee $i local.get $end i32.lt_u br_if $long
    end
    global.get $count if
      local.get $c global.get $previous i32.const 160 call $chunk i32.const -3 i32.ne
      if i32.const -1 return end
    end
    local.get $c local.get $h i32.const 160 call $chunk if i32.const -1 return end
    local.get $c i32.const 160 i64.load i64.const 0 i32.const 2048 i32.const 512 i32.const 2048 call $read
    local.tee $bytes i32.const 3 i32.lt_s if i32.const -1 return end
    ;; Named-root Anvil compound (type 10, empty name); not the network event frame.
    i32.const 512 i32.load i32.const 0xffffff i32.and i32.const 10 i32.ne if i32.const -1 return end
    local.get $c i32.const 160 i64.load call $free if i32.const -1 return end
    local.get $h global.set $previous
    global.get $count i32.const 1 i32.add global.set $count
    i32.const 514 i32.const 10 i32.store8
    local.get $c i32.const 0 i64.const 0 i32.const 0 i32.const 260 i32.const 4
    i32.const 514 local.get $bytes i32.const 2 i32.sub call $write local.tee $status if local.get $status return end
    i32.const 275 global.get $count i32.store8
    local.get $c i32.const 0 i64.const 0 i32.const 0 i32.const 256 i32.const 4
    i32.const 270 i32.const 7 call $write))
