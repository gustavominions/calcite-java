(module
  (import "calcite_v1" "event_subscribe" (func $subscribe (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 55 i32.const 1 i32.const 80 call $subscribe)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32) (param $target i64)
        (param $length i32) (result i32)
    (local $slot i32) (local $status i32)
    local.get $kind i32.eqz i32.eqz
    local.get $target i64.const 55 i64.ne i32.or
    local.get $length i32.const 49 i32.ne i32.or
    if i32.const -1 return end
    local.get $ctx i32.const 0 local.get $length call $input
    local.get $length i32.ne if i32.const -1 return end
    ;; Low byte of the new_slot NBT int in this fixed fixture frame.
    i32.const 15 i32.load8_u local.set $slot
    local.get $slot i32.const 8 i32.eq
    local.get $slot i32.const 5 i32.eq i32.or
    if
      local.get $ctx i32.const 1 call $cancel local.tee $status
      if local.get $status return end
      ;; Deliberate failure after a staged veto: the owner should discard the edit.
      local.get $slot i32.const 5 i32.eq if i32.const -1 return end
    end
    i32.const 0)
)
