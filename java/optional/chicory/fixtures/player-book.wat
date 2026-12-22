(module
  (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $grant (param i64 i32) (result i32)))
  (import "calcite_v1" "player_open_book" (func $book (param i64 i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "\0a\08\00\02\69\64\00\16\6d\69\6e\65\63\72\61\66\74\3a\77\72\69\74\74\65\6e\5f\62\6f\6f\6b\03\00\05\63\6f\75\6e\74\00\00\00\01\0a\00\0a\63\6f\6d\70\6f\6e\65\6e\74\73\0a\00\1e\6d\69\6e\65\63\72\61\66\74\3a\77\72\69\74\74\65\6e\5f\62\6f\6f\6b\5f\63\6f\6e\74\65\6e\74\08\00\05\74\69\74\6c\65\00\05\47\75\69\64\65\08\00\06\61\75\74\68\6f\72\00\04\47\65\6d\73\09\00\05\70\61\67\65\73\08\00\00\00\01\00\04\50\61\67\65\01\00\08\72\65\73\6f\6c\76\65\64\01\00\00\00")
  (data (i32.const 256) "\0a\08\00\02\69\64\00\0f\6d\69\6e\65\63\72\61\66\74\3a\73\74\6f\6e\65\03\00\05\63\6f\75\6e\74\00\00\00\01\00")
  (global $calls (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $c i64) (result i32)
    local.get $c i32.const 8 i32.const 1 i32.const 600 call $listen)
  (func (export "calcite_v1_on_call") (param $c i64) (param i32 i64 i32) (result i32)
    (local $p i64) i64.const 0x0100000100000001 local.set $p
    local.get $c i32.const 6 call $grant i32.eqz if
      local.get $c local.get $p i32.const 0 i32.const 152 call $book i32.const -7 i32.ne if unreachable end
      i32.const 0 return
    end
    local.get $c i64.const 0x0100000100000002 i32.const 0 i32.const 152 call $book i32.const -11 i32.ne if unreachable end
    local.get $c i64.const 0x0100000100000003 i32.const 0 i32.const 152 call $book i32.const -3 i32.ne if unreachable end
    local.get $c local.get $p i32.const 0 i32.const 0 call $book i32.const -1 i32.ne if unreachable end
    local.get $c local.get $p i32.const 256 i32.const 36 call $book i32.const -1 i32.ne if unreachable end
    local.get $c local.get $p i32.const 0 i32.const 3 call $book i32.const -14 i32.ne if unreachable end
    local.get $c local.get $p i32.const 0 i32.const 152 call $book if unreachable end
    global.get $calls i32.const 1 i32.add global.set $calls
    global.get $calls i32.const 1 i32.eq if i32.const -1 return end
    i32.const 0))
