;; NORMAL editor, LATE failing callback, OBSERVE reader: the latter two must not override the heal.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $cap (param i64 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (import "calcite_v1" "event_cancelled" (func $cancelled (param i64) (result i32)))
  (import "calcite_v1" "event_set_field" (func $set (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "entity_snapshot" (func $snapshot (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "entity_nbt_read" (func $nbt (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "data_write" (func $write (param i64 i32 i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $turn (mut i32) (i32.const 0))
  (data (i32.const 32) "amountreasonunknown")
  (data (i32.const 64) "\05\40\00\00\00\05\41\00\00\00\05\bf\80\00\00\05\7f\c0\00\00\03\00\00\00\02")
  (data (i32.const 128) "seenframe")
  (data (i32.const 144) "\0a\01\00\01n\00\00")
  (data (i32.const 2048) "\00\00\a0\40\00\00\a0\40\00\00\e0\40\00\00\10\41\00\00\e0\40")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 27
    local.get $ctx i32.const 4 call $cap i32.eqz if (result i32) i32.const 2
      else local.get $ctx i32.const 5 call $cap if (result i32) i32.const 3 else i32.const 1 end end
    i32.const 0 call $on)
  (func $amount (param $n i32) (result i32)
    (local $i i32)
    block $fail loop $next
      local.get $i i32.const 13 i32.add local.get $n i32.gt_u br_if $fail
      local.get $i i32.load offset=4096 i32.const 0x61060005 i32.eq
      local.get $i i32.load offset=4100 i32.const 0x6e756f6d i32.eq i32.and
      local.get $i i32.load8_u offset=4104 i32.const 116 i32.eq i32.and
      if local.get $i i32.load offset=4105 return end
      local.get $i i32.const 1 i32.add local.set $i br $next
    end end unreachable)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32 i64 i32) (result i32)
    (local $n i32) (local $i i32) (local $observer i32)
    global.get $turn local.tee $i i32.const 5 i32.ge_u if unreachable end
    local.get $i i32.const 1 i32.add global.set $turn
    local.get $ctx i64.const 0x0200000180000001 i32.const 256 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
    i32.const 344 i32.load i32.const 2048 local.get $i i32.const 4 i32.mul i32.add i32.load i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180000001 i32.const 512 i32.const 1500 call $nbt i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i64.const 0x0200000180000099 i32.const 512 i32.const 1500 call $nbt i32.const -3 i32.ne if unreachable end
    local.get $ctx i32.const 4 call $cap i32.eqz if
      ;; Edit succeeds, but a negative return rolls it back.
      local.get $ctx i32.const 32 i32.const 6 i32.const 69 i32.const 5 call $set if unreachable end
      i32.const -1 return
    end
    local.get $ctx i32.const 5 call $cap local.set $observer
    local.get $observer if
      local.get $ctx i32.const 32 i32.const 6 i32.const 69 i32.const 5 call $set i32.const -10 i32.ne if unreachable end
      local.get $ctx i32.const 0 call $cancel i32.const -10 i32.ne if unreachable end
      local.get $ctx call $cancelled local.get $i i32.eqz i32.ne if unreachable end
    else
      local.get $ctx i32.const 32 i32.const 6 i32.const 74 i32.const 5 call $set i32.const -1 i32.ne if unreachable end
      local.get $ctx i32.const 32 i32.const 6 i32.const 79 i32.const 5 call $set i32.const -1 i32.ne if unreachable end
      local.get $ctx i32.const 32 i32.const 6 i32.const 84 i32.const 5 call $set i32.const -1 i32.ne if unreachable end
      local.get $ctx i32.const 38 i32.const 6 i32.const 64 i32.const 5 call $set i32.const -10 i32.ne if unreachable end
      local.get $ctx i32.const 44 i32.const 7 i32.const 64 i32.const 5 call $set i32.const -9 i32.ne if unreachable end
      local.get $i i32.eqz if local.get $ctx i32.const 1 call $cancel if unreachable end
      else local.get $ctx i32.const 32 i32.const 6 i32.const 64 i32.const 5 call $set if unreachable end end
    end
    local.get $ctx i32.const 4096 i32.const 1024 call $input local.tee $n call $amount
    local.get $i i32.eqz if (result i32) i32.const 0x803f else i32.const 0x40 end
    i32.ne if unreachable end
    i32.const 149 global.get $turn i32.store8
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 128 i32.const 4 i32.const 144 i32.const 7 call $write if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 132 i32.const 5 i32.const 4096 local.get $n call $write))
