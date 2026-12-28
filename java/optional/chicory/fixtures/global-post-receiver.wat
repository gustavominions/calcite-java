;; MIT local read-only receiver with ABI1.1 message target/payload projection.
(module
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param i64) (result i32) i32.const 0)
  (func (export "calcite_v1_on_call") (param $cx i64) (param $kind i32) (param $ch i64) (param $len i32) (result i32)
    local.get $kind i32.const 3 i32.ne if unreachable end
    i32.const 0 local.get $ch i64.store
    local.get $cx i32.const 8 local.get $len call $input local.get $len i32.ne if unreachable end
    local.get $cx i32.const 0 local.get $len i32.const 8 i32.add call $output))
