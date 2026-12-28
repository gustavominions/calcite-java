(module
 (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
 (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
 (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
 (memory (export "memory") 1 1)
 (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65559)
 (func (export "calcite_v1_on_load") (param $c i64) (result i32)
   local.get $c i32.const 39 i32.const 1 i32.const 0 call $listen if unreachable end
   local.get $c i32.const 80 i32.const 1 i32.const 8 call $listen if unreachable end
   local.get $c i32.const 80 i32.const 3 i32.const 16 call $listen if unreachable end
   local.get $c i32.const 81 i32.const 1 i32.const 24 call $listen)
 (func (export "calcite_v1_on_call") (param $c i64) (param $kind i32) (param $target i64) (param $len i32) (result i32)
   local.get $c i32.const 256 i32.const 1024 call $input local.get $len i32.ne if unreachable end
   local.get $c i32.const 256 local.get $len call $output)
 (func (export "calcite_v1_on_unload") (param i64) (result i32) i32.const 0))
