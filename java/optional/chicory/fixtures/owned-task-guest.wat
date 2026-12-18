;; MIT, authored Calcite Java fixture. No ambient imports; no data segment or memory growth.
(module
  (import "calcite_v1" "invocation_input"
    (func $read (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output"
    (func $publish (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "task_schedule"
    (func $schedule (param i64 i32 i64 i32 i32 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "task_cancel" (func $cancel (param i64 i64) (result i32)))
  (memory (export "memory") 1 1)
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param i64) (result i32) i32.const 0)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32)
        (param $target i64) (param $length i32) (result i32)
    (local $status i32)
    ;; Isolated explicit cancel and return-failure rollback commands.
    local.get $kind i32.const 1 i32.eq local.get $kind i32.const 3 i32.eq i32.or
    if
      local.get $ctx local.get $target call $cancel local.set $status
      local.get $kind i32.const 3 i32.eq local.get $status i32.eqz i32.and
      if i32.const -1 return end
      local.get $status return
    end
    ;; Both phases borrow exactly the host-supplied input. Test inputs are at most 32 bytes.
    local.get $ctx i32.const 16 i32.const 32 call $read drop
    local.get $kind i32.const 2 i32.eq
    if (result i32)
      ;; Verify the actual i64 callback target carried across the native and Java bridges.
      i32.const 8 local.get $target i64.store
      local.get $ctx i32.const 8 local.get $length i32.const 8 i32.add call $publish
    else
      ;; Only the isolated registration loan understands this fixed synthetic handle.
      local.get $ctx i32.const 1 local.get $target
      i32.const 0 i32.const 0 i32.const -1 i32.const 16 local.get $length
      i32.const 8 call $schedule
      local.tee $status i32.eqz
      if
        ;; One call can remove its own pending scheduling proposal before acceptance.
        local.get $kind i32.const 4 i32.eq
        if local.get $ctx i32.const 8 i64.load call $cancel return end
        local.get $ctx i32.const 8 i32.const 8 call $publish drop
      end
      local.get $status
    end))
