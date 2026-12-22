(module
  (import "calcite_v1" "channel_register" (func $register (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $read (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $write (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "custom_payload_send" (func $send (param i64 i64 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    i32.const 0 i32.const 0x3a646f6d i32.store
    i32.const 4 i32.const 0x676e6970 i32.store
    local.get $ctx i32.const 0 i32.const 8 i32.const 24 call $register)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32) (param $target i64) (param $len i32) (result i32)
    (local $handle i64)
    local.get $kind i32.const 3 i32.eq
    if
      local.get $target i64.eqz i32.eqz if i32.const -1 return end
      i64.const 0x0900000000000000 local.set $handle
    else
      local.get $kind i32.const 2 i32.ne if i32.const -1 return end
      local.get $target local.set $handle
    end
    local.get $ctx i32.const 32 local.get $len call $read
    local.get $len i32.ne if i32.const -1 return end
    local.get $ctx local.get $handle i32.const 0 i32.const 8 i32.const 32 local.get $len call $send
    if i32.const -1 return end
    local.get $kind i32.const 2 i32.eq
    local.get $len i32.const 1 i32.eq i32.and
    i32.const 32 i32.load8_u i32.const 222 i32.eq i32.and
    if i32.const -10 return end
    local.get $ctx i32.const 32 local.get $len call $write))
