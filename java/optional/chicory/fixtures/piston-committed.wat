;; ABI 1.10 event with only established 1.1 imports; no capability beyond persistence.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (import "calcite_v1" "event_cancelled" (func $cancelled (param i64) (result i32)))
  (import "calcite_v1" "event_set_field" (func $set (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "entity_snapshot" (func $snapshot (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "entity_nbt_read" (func $nbt (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "entities_in_box" (func $box (param i64 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "data_write" (func $write (param i64 i32 i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $turn (mut i32) (i32.const 0))
  (data (i32.const 32) "extret")
  (data (i32.const 64) "statesunknown")
  (data (i32.const 96) "orbrocketsnowfireball")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65546)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    ;; Unimplemented later IDs remain unsupported.
    local.get $ctx i32.const 74 i32.const 1 i32.const 0 call $on i32.const -1 i32.ne if unreachable end
    local.get $ctx i32.const 75 i32.const 1 i32.const 0 call $on)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32) (param $target i64) (param $len i32) (result i32)
    (local $key i32) (local $size i32)
    local.get $target i64.const 75 i64.ne if unreachable end
    local.get $ctx i32.const 1 call $cancel i32.const -10 i32.ne if unreachable end
    local.get $ctx call $cancelled if unreachable end
    local.get $ctx i32.const 64 i32.const 6 i32.const 0 i32.const 0 call $set i32.const -10 i32.ne if unreachable end
    local.get $ctx i32.const 70 i32.const 7 i32.const 0 i32.const 0 call $set i32.const -9 i32.ne if unreachable end
    ;; Same actual residents are still lent after changing the blocks.
    i32.const 128 i32.const 0 i32.store
    i32.const 132 i32.const 64 i32.store
    i32.const 136 i32.const 0 i32.store
    i32.const 140 i32.const 1 i32.store
    i32.const 144 i32.const 66 i32.store
    i32.const 148 i32.const 1 i32.store
    local.get $ctx i64.const 0x0300000100000000 i32.const 128 i32.const 24 i32.const 200 i32.const 288 call $box i32.const 288 i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180000001 i32.const 500 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
    i32.const 588 f32.load f32.const 7 f32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180000001 i32.const 1024 i32.const 4096 call $nbt i32.const 10 i32.lt_s if unreachable end
    local.get $ctx i64.const 0x0200000180001234 i32.const 1024 i32.const 4096 call $nbt i32.const -3 i32.ne if unreachable end
    ;; Four other admitted families in a different block of the same world.
    i32.const 128 i32.const 12 i32.store
    i32.const 136 i32.const 12 i32.store
    i32.const 140 i32.const 12 i32.store
    i32.const 148 i32.const 12 i32.store
    local.get $ctx i64.const 0x0300000100000000 i32.const 128 i32.const 24 i32.const 200 i32.const 384 call $box i32.const 384 i32.ne if unreachable end
    i32.const 200 i64.load i64.const 144115194518306819 i64.ne if unreachable end
    local.get $ctx i64.const 144115194518306819 i32.const 1024 i32.const 4096 call $nbt local.tee $size i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 96 i32.const 3 i32.const 1024 local.get $size call $write if unreachable end
    i32.const 296 i64.load i64.const 144115194518306820 i64.ne if unreachable end
    local.get $ctx i64.const 144115194518306820 i32.const 1024 i32.const 4096 call $nbt local.tee $size i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 99 i32.const 6 i32.const 1024 local.get $size call $write if unreachable end
    i32.const 392 i64.load i64.const 144115194518306821 i64.ne if unreachable end
    local.get $ctx i64.const 144115194518306821 i32.const 1024 i32.const 4096 call $nbt local.tee $size i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 105 i32.const 4 i32.const 1024 local.get $size call $write if unreachable end
    i32.const 488 i64.load i64.const 144115194518306822 i64.ne if unreachable end
    local.get $ctx i64.const 144115194518306822 i32.const 1024 i32.const 4096 call $nbt local.tee $size i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 109 i32.const 8 i32.const 1024 local.get $size call $write if unreachable end
    local.get $ctx i32.const 8192 i32.const 4096 call $input local.get $len i32.ne if unreachable end
    global.get $turn i32.eqz if i32.const 32 local.set $key
    else global.get $turn i32.const 1 i32.ne if unreachable end i32.const 35 local.set $key end
    global.get $turn i32.const 1 i32.add global.set $turn
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 local.get $key i32.const 3 i32.const 8192 local.get $len call $write))
