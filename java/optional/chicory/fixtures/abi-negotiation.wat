;; The host ABI and guest marker intentionally travel through different functions.
(module
  (import "calcite_v1" "abi_version"       (func (param i64 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param i64) (result i32)
    local.get 0 i32.const 16 call 0 drop
    local.get 0 i32.const 16 i32.const 4 call 1)
  (func (export "calcite_v1_on_call") (param i64 i32 i64 i32) (result i32)
    i32.const 19))
