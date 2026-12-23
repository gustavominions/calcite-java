;; Existing ABI 1.1 entity_nbt_read: a player view is borrowed only when explicitly requested.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "entity_nbt_read" (func $read (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "take_result" (func $take (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "data_write" (func $write (param i64 i32 i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $turn (mut i32) (i32.const 0))
  (data (i32.const 0) "secondthird")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 15 i32.const 1 i32.const 32 call $on)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32 i64 i32) (result i32)
    (local $turn i32) (local $n i32)
    global.get $turn local.tee $turn i32.const 1 i32.add global.set $turn
    ;; Wrong world and stale are rejected before any inventory/NBT capture.
    local.get $ctx i64.const 0x0200000100000003 i32.const 128 i32.const 4096 call $read i32.const -11 i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000100000099 i32.const 128 i32.const 4096 call $read i32.const -3 i32.ne if unreachable end
    local.get $turn i32.eqz if i32.const 0 return end
    local.get $turn i32.const 3 i32.eq if
      local.get $ctx i64.const 0x0200000100000001 i32.const 128 i32.const 4096 call $read i32.const -3 i32.ne if unreachable end
      i32.const 0 return
    end
    ;; Ask once; a short buffer retains the captured bytes. The retry does not read the owner.
    local.get $ctx i64.const 0x0200000100000001 i32.const 128 i32.const 1 call $read local.tee $n i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i32.const 128 i32.const 4096 call $take local.get $n i32.ne if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0
    local.get $turn i32.const 1 i32.eq if (result i32) i32.const 0 else i32.const 6 end
    local.get $turn i32.const 1 i32.eq if (result i32) i32.const 6 else i32.const 5 end
    i32.const 128 local.get $n call $write))
