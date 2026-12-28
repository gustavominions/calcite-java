;; MIT local ABI1.1 fixture. No WASI, network, files, native libraries or world authority.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "message_send_plugin" (func $send (param i64 i32 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "message_send" (func $self (param i64 i32 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $cap (param i64 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 512) "receiver")
  (data (i32.const 544) "not_here")
  (global $turn (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $cx i64) (result i32)
    local.get $cx i32.const 39 i32.const 1 i32.const 256 call $on)
  (func (export "calcite_v1_on_call") (param $cx i64) (param $kind i32)
        (param $channel i64) (param $length i32) (result i32)
    (local $i i32)
    (local $status i32)
    local.get $kind i32.const 3 i32.eq
    if
      i32.const 0 local.get $channel i64.store
      local.get $cx i32.const 8 local.get $length call $input local.get $length i32.ne if unreachable end
      local.get $cx i32.const 0 local.get $length i32.const 8 i32.add call $output return
    end
    global.get $turn i32.const 1 i32.add global.set $turn
    ;; A second callback returns negative after staging: it must leave no messages.
    global.get $turn i32.const 2 i32.eq
    if
      local.get $cx i32.const 0 i64.const 0 i32.const 2222 i32.const -1 i32.const 0 i32.const 0 call $self
      if unreachable end i32.const -1 return
    end
    global.get $turn i32.const 1 i32.ne if i32.const 0 return end
    local.get $cx i32.const 5 call $cap
    if
      local.get $cx i32.const 544 i32.const 8 i32.const 0 i32.const 0 i32.const 1 call $send
      i32.const -9 i32.ne if unreachable end
      ;; 300 explicit sends, input bytes are changed after every import.
      loop $batch
        i32.const 768 local.get $i i32.store
        local.get $cx i32.const 512 i32.const 8
        local.get $i i32.const 768 i32.const 4 call $send
        if unreachable end
        local.get $i i32.const 1 i32.add local.tee $i i32.const 300 i32.lt_u br_if $batch
      end
    else
      local.get $cx i32.const 512 i32.const 8 i32.const 9999 i32.const 0 i32.const 0 call $send
      i32.const -7 i32.ne if unreachable end
    end
    local.get $cx i32.const 0 i64.const 0 i32.const -1 i32.const 0 i32.const 0 i32.const 0 call $self))
