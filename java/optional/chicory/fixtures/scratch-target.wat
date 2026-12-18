;; Successful positive load status with a target map, read by a later invocation.
(module
  (import "calcite_v1" "abi_version"       (func (param i64 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "scratch_read"      (func (param i64 i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "scratch_free"      (func (param i64 i64) (result i32)))
  (import "calcite_v1" "take_result"       (func (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param i64) (result i32)
    local.get 0 i32.const 20 call 0 drop
    local.get 0 i32.const 20 i32.const 4 call 1 drop
    i32.const 7)
  (func (export "calcite_v1_on_call") (param i64 i32 i64 i32) (result i32)
    local.get 0 local.get 2 i64.const 1 i32.const -1 i32.const -1 i32.const 0 call 2 drop
    local.get 0 i32.const 31 local.get 0 i32.const 31 i32.const 16 call 4 call 1)
  (func (export "calcite_v1_on_unload") (param i64) (result i32)
    local.get 0 i64.const 0x0800000100000000 call 3))
