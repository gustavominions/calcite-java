(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $grant (param i64 i32) (result i32)))
  (import "calcite_v1" "player_inventory" (func $inventory (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "inventory_get" (func $get (param i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_set" (func $set (param i64 i64 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "\0a\08\00\02\69\64\00\11\6d\69\6e\65\63\72\61\66\74\3a\64\69\61\6d\6f\6e\64\03\00\05\63\6f\75\6e\74\00\00\00\03\00")
  (data (i32.const 2048) "\0a\08\00\02\69\64\00\14\6d\69\6e\65\63\72\61\66\74\3a\69\72\6f\6e\5f\62\6f\6f\74\73\00")
  (data (i32.const 2077) "\0a\08\00\02\69\64\00\17\6d\69\6e\65\63\72\61\66\74\3a\69\72\6f\6e\5f\6c\65\67\67\69\6e\67\73\00")
  (data (i32.const 2109) "\0a\08\00\02\69\64\00\19\6d\69\6e\65\63\72\61\66\74\3a\69\72\6f\6e\5f\63\68\65\73\74\70\6c\61\74\65\00")
  (data (i32.const 2143) "\0a\08\00\02\69\64\00\15\6d\69\6e\65\63\72\61\66\74\3a\69\72\6f\6e\5f\68\65\6c\6d\65\74\00")
  (data (i32.const 2173) "\0a\08\00\02\69\64\00\10\6d\69\6e\65\63\72\61\66\74\3a\73\68\69\65\6c\64\00")
  (global $calls (mut i32) (i32.const 0))
  (global $old (mut i64) (i64.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 8 i32.const 1 i32.const 600 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $inv i64)
    local.get $c i64.const 0x0100000100000002 i32.const 640 call $inventory i32.const -11 i32.ne if unreachable end
    local.get $c i64.const 0x0100000100000001 i32.const 640 call $inventory if unreachable end
    i32.const 640 i64.load local.set $inv
    local.get $c i32.const 2 call $grant i32.eqz if
      local.get $c local.get $inv i32.const 0 i32.const 0 i32.const 38 call $set i32.const -7 i32.ne if unreachable end
      i32.const 0 return end
    global.get $old i64.eqz if else
      local.get $c global.get $old i32.const 0 i32.const 0 i32.const 38 call $set i32.const -3 i32.ne if unreachable end end
    local.get $inv global.set $old
    global.get $calls i32.const 3 i32.ge_u if
      ;; change in reverse order; the owner emits physical equipment in slot order.
      local.get $c local.get $inv i32.const 40 i32.const 2173 global.get $calls i32.const 3 i32.eq if (result i32) i32.const 25 else i32.const 0 end call $set if unreachable end
      local.get $c local.get $inv i32.const 39 i32.const 2143 global.get $calls i32.const 3 i32.eq if (result i32) i32.const 30 else i32.const 0 end call $set if unreachable end
      local.get $c local.get $inv i32.const 38 i32.const 2109 global.get $calls i32.const 3 i32.eq if (result i32) i32.const 34 else i32.const 0 end call $set if unreachable end
      local.get $c local.get $inv i32.const 37 i32.const 2077 global.get $calls i32.const 3 i32.eq if (result i32) i32.const 32 else i32.const 0 end call $set if unreachable end
      local.get $c local.get $inv i32.const 36 i32.const 2048 global.get $calls i32.const 3 i32.eq if (result i32) i32.const 29 else i32.const 0 end call $set if unreachable end
      global.get $calls i32.const 1 i32.add global.set $calls
      i32.const 0 return end
    local.get $c local.get $inv i32.const 41 i32.const 0 i32.const 38 call $set i32.const -1 i32.ne if unreachable end
    local.get $c local.get $inv i32.const 2 i32.const 0 i32.const 3 call $set i32.const -14 i32.ne if unreachable end
    local.get $c local.get $inv i32.const 0 i32.const 0 i32.const 38 call $set if unreachable end
    local.get $c local.get $inv i32.const 0 i32.const 700 i32.const 120 call $get i32.const 38 i32.ne if unreachable end
    local.get $c local.get $inv i32.const 36 i32.const 0 i32.const 38 call $set if unreachable end
    local.get $c local.get $inv i32.const 40 i32.const 0 i32.const 0 call $set if unreachable end
    local.get $c local.get $inv i32.const 40 i32.const 700 i32.const 120 call $get if unreachable end
    global.get $calls i32.const 1 i32.add global.set $calls
    global.get $calls i32.const 1 i32.eq if i32.const -1 return end
    i32.const 0))
