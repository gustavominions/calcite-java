(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "player_send_title" (func $title (param i64 i64 i32 i32 i32 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "player_clear_title" (func $clear (param i64 i64 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "\0a\08\00\04\74\65\78\74\00\05\68\65\6c\6c\6f\08\00\05\63\6f\6c\6f\72\00\07\23\30\30\61\42\63\44\00")
  (data (i32.const 64) "\0a\08\00\09\74\72\61\6e\73\6c\61\74\65\00\0a\74\69\74\6c\65\2e\74\65\73\74\08\00\08\66\61\6c\6c\62\61\63\6b\00\06\62\61\63\6b\75\70\00")
  (data (i32.const 128) "\08\00\00")
  (data (i32.const 144) "\0a\08\00\08\73\65\6c\65\63\74\6f\72\00\02\40\61\00")
  (data (i32.const 224) "\08\00\01x\00")
  (data (i32.const 256) "\0a\08\00\04\74\65\78\74\00\0e\54\72\69\61\6c\20\63\6f\6d\70\6c\65\74\65\08\00\05\63\6f\6c\6f\72\00\04\67\6f\6c\64\01\00\04\62\6f\6c\64\01\00")
  (data (i32.const 384) "\08\00\0d\4e\c3\b8\72\74\68\20\ed\a0\be\ed\b7\ad")
  (global $calls (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 8 i32.const 1 i32.const 240 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $p i64) i64.const 0x0100000100000001 local.set $p
    local.get $c local.get $p i32.const 0 i32.const 0 i32.const 0 i32.const 0
      i32.const 1 i32.const 2147483647 i32.const 0 call $title i32.const -1 i32.ne if unreachable end
    local.get $c local.get $p i32.const 0 i32.const 0 i32.const 0 i32.const 0
      i32.const 0 i32.const -1 i32.const 1 call $title i32.const -1 i32.ne if unreachable end
    local.get $c i64.const 0x0100000100000002 i32.const 0 call $clear i32.const -11 i32.ne if unreachable end
    local.get $c i64.const 0x01000001000000aa i32.const 0 call $clear i32.const -3 i32.ne if unreachable end
    local.get $c local.get $p i32.const 2 call $clear i32.const -1 i32.ne if unreachable end
    local.get $c local.get $p i32.const 224 i32.const 5 i32.const 0 i32.const 0
      i32.const 0 i32.const 0 i32.const 0 call $title i32.const -14 i32.ne if unreachable end
    local.get $c local.get $p i32.const 144 i32.const 17 i32.const 0 i32.const 0
      i32.const 0 i32.const 0 i32.const 0 call $title i32.const -4 i32.ne if unreachable end
    local.get $c local.get $p i32.const 0 i32.const 33 i32.const 128 i32.const 3
      i32.const 0 i32.const 2 i32.const 9 call $title if unreachable end
    local.get $c local.get $p i32.const -1 i32.const 0 i32.const 64 i32.const 45
      i32.const 9 i32.const 0 i32.const 0 call $title if unreachable end
    local.get $c local.get $p i32.const 0 i32.const 0 i32.const 0 i32.const 0
      i32.const 0 i32.const 0 i32.const 2147483647 call $title if unreachable end
    local.get $c local.get $p i32.const 0 call $clear if unreachable end
    local.get $c local.get $p i32.const 1 call $clear if unreachable end
    local.get $c local.get $p i32.const 256 i32.const 47 i32.const 384 i32.const 16
      i32.const 10 i32.const 70 i32.const 20 call $title if unreachable end
    global.get $calls i32.const 1 i32.add global.set $calls
    global.get $calls i32.const 2 i32.eq if i32.const -1 return end
    i32.const 0))
