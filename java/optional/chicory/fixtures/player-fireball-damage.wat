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
  (data (i32.const 32) "amountknockback")
  (data (i32.const 64) "\05\40\00\00\00\06\3f\d0\00\00\00\00\00\00")
  (data (i32.const 128) "ab")
  (data (i32.const 2048) "\00\00\a0\41\00\00\a0\41")
  (data (i32.const 2060) "\41\a0\00\00\41\a0\00\00")
  (data (i32.const 2080) "\01\00\00\80\01\00\00\02\01\00\00\80\01\00\00\02")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 25
    local.get $ctx i32.const 5 call $cap if (result i32) i32.const 3 else i32.const 1 end
    i32.const 0 call $on)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32 i64 i32) (result i32)
    (local $i i32) (local $n i32) (local $j i32) (local $found i32) (local $attacker i64)
    global.get $turn local.tee $i i32.const 2 i32.ge_u if unreachable end
    local.get $i i32.const 1 i32.add global.set $turn
    i32.const 2080 local.get $i i32.const 8 i32.mul i32.add i64.load local.set $attacker
    local.get $ctx local.get $attacker i32.const 352 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
    local.get $ctx local.get $attacker i32.const 512 i32.const 1024 call $nbt i32.const 8 i32.lt_s if unreachable end
    local.get $ctx i64.const 0x0200000100000001 i32.const 256 i32.const 96 call $snapshot i32.const 96 i32.ne if unreachable end
    i32.const 344 i32.load i32.const 2048 local.get $i i32.const 4 i32.mul i32.add i32.load i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000100000001 i32.const 512 i32.const 1500 call $nbt local.set $n
    ;; Node names and typed health in the currently owned player NBT.
    block $done loop $next
      local.get $j i32.const 13 i32.add local.get $n i32.gt_u br_if $done
      local.get $j i32.load offset=512 i32.const 0x48060005 i32.eq
      local.get $j i32.load offset=516 i32.const 0x746c6165 i32.eq i32.and
      local.get $j i32.load8_u offset=520 i32.const 104 i32.eq i32.and if
        local.get $j i32.load offset=521 i32.const 2060 local.get $i i32.const 4 i32.mul i32.add i32.load i32.eq local.set $found
        br $done
      end
      local.get $j i32.const 1 i32.add local.set $j br $next
    end end
    local.get $found i32.eqz if unreachable end
    ;; Fire is already set to 100 when the owner is lent to this event.
    i32.const 0 local.set $j i32.const 0 local.set $found
    block $fire_done loop $fire_next
      local.get $j i32.const 9 i32.add local.get $n i32.gt_u br_if $fire_done
      local.get $j i32.load offset=512 i32.const 0x46040002 i32.eq
      local.get $j i32.load offset=516 i32.const 0x00657269 i32.eq i32.and if
        local.get $j i32.load8_u offset=520 i32.const 100 i32.eq local.set $found
        br $fire_done
      end
      local.get $j i32.const 1 i32.add local.set $j br $fire_next
    end end
    local.get $found i32.eqz if unreachable end
    local.get $ctx i32.const 4096 i32.const 1024 call $input local.set $n
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 128 local.get $i i32.add i32.const 1 i32.const 4096 local.get $n call $write if unreachable end
    local.get $ctx i32.const 5 call $cap if
      local.get $ctx call $cancelled local.get $i i32.eqz i32.ne if unreachable end
      local.get $ctx i32.const 32 i32.const 6 i32.const 64 i32.const 5 call $set i32.const -10 i32.ne if unreachable end
      i32.const 0 return
    end
    local.get $i i32.eqz if local.get $ctx i32.const 1 call $cancel return end
    local.get $ctx i32.const 32 i32.const 6 i32.const 64
      i32.const 5 call $set if unreachable end
    local.get $ctx i32.const 38 i32.const 9 i32.const 69
      i32.const 9 call $set))
