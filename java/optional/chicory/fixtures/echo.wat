;; A straight-line calcite_v1 plugin, intentionally written without a compiler runtime or WASI.
(module
  (import "calcite_v1" "abi_version"       (func (param i64 i32) (result i32)))
  (import "calcite_v1" "has_feature"       (func (param i64 i32) (result i32)))
  (import "calcite_v1" "has_capability"    (func (param i64 i32) (result i32)))
  (import "calcite_v1" "last_error"        (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "log"               (func (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "plugin_id"         (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input"  (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "take_result"       (func (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param i64) (result i32)
    local.get 0 i32.const 0 call 1 drop
    local.get 0 i32.const 31 call 2 drop
    local.get 0 i32.const 1 i32.const 0 call 3 drop
    local.get 0 i32.const 65532 call 0 drop
    local.get 0 i32.const 65532 i32.const 4 call 7)
  (func (export "calcite_v1_on_call") (param i64 i32 i64 i32) (result i32)
    local.get 0 i32.const 0 local.get 3 call 6 drop
    local.get 0 i32.const 2 i32.const 0 local.get 3 call 4 drop
    local.get 0 i32.const 0 local.get 3 call 7)
  (func (export "calcite_v1_on_unload") (param i64) (result i32)
    local.get 0 i32.const -1 i32.const 0 call 5 drop
    local.get 0 i32.const 1
    local.get 0 i32.const 1 i32.const 256 call 8 call 7))
