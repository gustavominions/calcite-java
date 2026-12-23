(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (import "calcite_v1" "entities_in_box" (func $box (param i64 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "entity_nbt_read" (func $read (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 8192) "\04\00\05\77\6f\72\6c\64\03\00\00\01\00\00\00\00\0b\00\03\70\6f\73\00\00\00\03\00\00\00\03\00\00\00\40\00\00\00\03\01\00\09\65\78\74\65\6e\64\69\6e\67\01\09\00\06\62\6c\6f\63\6b\73\0b\00\00\00\01\00\00\00\03\00\00\00\04\00\00\00\40\00\00\00\03\09\00\09\64\65\73\74\72\6f\79\65\64\00\00\00\00\00\09\00\08\61\66\66\65\63\74\65\64\0b\00\00\00\03\00\00\00\03\00\00\00\03\00\00\00\40\00\00\00\03\00\00\00\03\00\00\00\04\00\00\00\40\00\00\00\03\00\00\00\03\00\00\00\05\00\00\00\40\00\00\00\03")
  (func $contains (param $len i32) (param $ref i32) (param $n i32) (result i32)
    (local $i i32) (local $j i32)
    block $no loop $position
      local.get $i local.get $n i32.add local.get $len i32.gt_u br_if $no
      i32.const 0 local.set $j
      block $mismatch loop $byte
        local.get $j local.get $n i32.eq if i32.const 1 return end
        i32.const 12288 local.get $i i32.add local.get $j i32.add i32.load8_u
        local.get $ref local.get $j i32.add i32.load8_u i32.ne br_if $mismatch
        local.get $j i32.const 1 i32.add local.set $j br $byte
      end end
      local.get $i i32.const 1 i32.add local.set $i br $position
    end end i32.const 0)
  (global $turn (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 13 i32.const 1 i32.const 0 call $on if unreachable end
    local.get $ctx i32.const 37 i32.const 1 i32.const 0 call $on)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param i32) (param $target i64) (param $len i32) (result i32)
    (local $n i32) (local $i i32) (local $health i32) (local $noai i32)
    local.get $target i32.wrap_i64 i32.const 37 i32.eq if
      local.get $ctx i32.const 12288 i32.const 2048 call $input local.get $len i32.ne if unreachable end
      local.get $len i32.const 8192 i32.const 16 call $contains i32.eqz if unreachable end
      local.get $len i32.const 8208 i32.const 22 call $contains i32.eqz if unreachable end
      local.get $len i32.const 8230 i32.const 13 call $contains i32.eqz if unreachable end
      local.get $len i32.const 8243 i32.const 30 call $contains i32.eqz if unreachable end
      local.get $len i32.const 8273 i32.const 17 call $contains i32.eqz if unreachable end
      local.get $len i32.const 8290 i32.const 64 call $contains i32.eqz if unreachable end
    end
    i32.const 12 i32.const 1 i32.store
    i32.const 16 i32.const 65 i32.store
    i32.const 20 i32.const 1 i32.store
    i32.const 0 i32.const 0 i32.store
    i32.const 4 i32.const 65 i32.store
    i32.const 8 i32.const 0 i32.store
    local.get $ctx i64.const 0x0300000100000001 i32.const 0 i32.const 24 i32.const 400 i32.const 4096 call $box i32.const -11 i32.ne if unreachable end
    local.get $ctx i64.const 0x0300000100000010 i32.const 0 i32.const 24 i32.const 400 i32.const 4096 call $box i32.const -3 i32.ne if unreachable end
    local.get $ctx i64.const 0x0300000100000000 i32.const 0 i32.const 12 i32.const 400 i32.const 4096 call $box i32.const -14 i32.ne if unreachable end
    i32.const 12 i32.const 16384 i32.store
    local.get $ctx i64.const 0x0300000100000000 i32.const 0 i32.const 24 i32.const 400 i32.const 4096 call $box i32.const -1 i32.ne if unreachable end
    i32.const 12 i32.const 1 i32.store
    local.get $ctx i64.const 0x0300000100000000 i32.const 0 i32.const 24 i32.const 400 i32.const 4096 call $box i32.const 288 i32.ne if unreachable end
    i32.const 400 i64.load i64.const 0x0200000100000003 i64.ne if unreachable end
    i32.const 496 i64.load i64.const 0x0200000180000001 i64.ne if unreachable end
    i32.const 592 i64.load i64.const 0x0200000180000002 i64.ne if unreachable end
    ;; Inclusive floored bounds exclude only the player on the far cell.
    i32.const 12 i32.const 0 i32.store
    local.get $ctx i64.const 0x0300000100000000 i32.const 0 i32.const 24 i32.const 400 i32.const 4096 call $box i32.const 192 i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180000002 i32.const 4096 i32.const 1024 call $read i32.const 16 i32.lt_s if unreachable end
    local.get $ctx i64.const 7 i32.const 0 i32.const 0 call $read i32.const -2 i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180001234 i32.const 0 i32.const 0 call $read i32.const -3 i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180000064 i32.const 0 i32.const 0 call $read i32.const -11 i32.ne if unreachable end
    local.get $ctx i64.const 0x0200000180000001 i32.const 32 i32.const 1 call $read local.set $n
    local.get $n i32.const 8 i32.le_s if unreachable end
    local.get $ctx i64.const 0x0200000180000001 i32.const 32 i32.const 32000 call $read local.get $n i32.ne if unreachable end
    i32.const 32 i32.load8_u i32.const 10 i32.ne if unreachable end
    i32.const 33 local.set $i
    block $done loop $next
      local.get $i i32.const 12 i32.add i32.const 32 local.get $n i32.add i32.gt_u br_if $done
      ;; FLOAT Health (network NBT). Check that damage between calls is immediately visible.
      local.get $i i32.load i32.const 0x48060005 i32.eq if
        local.get $i i32.load offset=4 i32.const 0x746c6165 i32.eq
        local.get $i i32.load8_u offset=8 i32.const 104 i32.eq i32.and if
          local.get $i i32.load offset=9 global.get $turn i32.eqz if (result i32) i32.const 0x2041 else i32.const 0xe040 end
          i32.eq local.set $health end end
      local.get $i i32.load i32.const 0x4e040001 i32.eq if
        local.get $i i32.load offset=4 i32.const 0x0149416f i32.eq local.set $noai end
      local.get $i i32.const 1 i32.add local.set $i br $next
    end end
    local.get $health local.get $noai i32.and i32.eqz if unreachable end
    global.get $turn i32.const 1 i32.add global.set $turn
    local.get $ctx i32.const 1 call $cancel))
