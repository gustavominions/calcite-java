;; MIT local fixture: verified player posts and successful-only self global net posts.
(module
  (import "calcite_v1" "event_subscribe" (func $on (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "channel_register" (func $register (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "has_capability" (func $cap (param i64 i32) (result i32)))
  (import "calcite_v1" "player_by_name" (func $find (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "player_location" (func $loc (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "player_name" (func $name (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "message_send" (func $post (param i64 i32 i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $output (param i64 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 256) "Alex")
  (data (i32.const 272) "Steve")
  (data (i32.const 288) "mod:mail")
  (global $alex (mut i32) (i32.const 0))
  (global $steve (mut i32) (i32.const 0))
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $cx i64) (result i32)
    local.get $cx i32.const 17 call $cap if
      local.get $cx i32.const 288 i32.const 8 i32.const 24 call $register if unreachable end
    end
    local.get $cx i32.const 3 i32.const 1 i32.const 128 call $on)
  (func (export "calcite_v1_on_call") (param $cx i64) (param $kind i32)
        (param $ch i64) (param $len i32) (result i32)
    (local $h i64)
    (local $n i32)
    local.get $kind i32.const 3 i32.eq if
      local.get $cx i64.const 56 i64.shr_u i32.wrap_i64 i32.const 15 i32.and
      i32.const 4 i32.eq if
        local.get $cx i32.const 16 local.get $len call $input local.get $len i32.ne if unreachable end
        local.get $cx i32.const 0 i64.const 0 i32.const -2 i32.const 16 local.get $len i32.const 0 call $post if unreachable end
        i32.const 16 i32.load8_u i32.const 255 i32.eq if i32.const -1 return end
        i32.const 0 return
      end
      local.get $ch i64.const 4294967294 i64.eq if
        local.get $cx i32.const 16 local.get $len call $input local.get $len i32.ne if unreachable end
        local.get $cx i32.const 16 local.get $len call $output return
      end
      local.get $cx i32.const 16 i32.const 8 call $input i32.const 8 i32.ne if unreachable end
      i32.const 16 i64.load local.set $h
      local.get $cx local.get $h i32.const 32 i32.const 40 call $loc
      i32.const 0 i32.lt_s if unreachable end
      local.get $cx local.get $h i32.const 80 i32.const 16 call $name local.set $n
      local.get $n i32.const 0 i32.lt_s if unreachable end
      local.get $cx i32.const 80 local.get $n call $output return
    end
    ;; A wrong kind, a stale live handle, and an offline retention flag must not be accepted.
    local.get $cx i32.const 1 i64.const 0x0200000100000001 i32.const 1 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -2 i32.ne if unreachable end
    local.get $cx i32.const 1 i64.const 0x010000010000ffff i32.const 1 i32.const 0 i32.const 0 i32.const 0 call $post i32.const -3 i32.ne if unreachable end
    local.get $cx i32.const 1 i64.const 0x0100000100000001 i32.const 1 i32.const 0 i32.const 0 i32.const 1 call $post i32.const -4 i32.ne if unreachable end
    global.get $alex i32.eqz if
      local.get $cx i32.const 256 i32.const 4 i32.const 16 call $find i32.eqz if
        local.get $cx i32.const 1 i32.const 16 i64.load i32.const 11 i32.const 16 i32.const 8 i32.const 0 call $post if unreachable end
        i32.const 1 global.set $alex
      end
    end
    global.get $steve i32.eqz if
      local.get $cx i32.const 272 i32.const 5 i32.const 16 call $find i32.eqz if
        local.get $cx i32.const 1 i32.const 16 i64.load i32.const 12 i32.const 16 i32.const 8 i32.const 0 call $post if unreachable end
        i32.const 1 global.set $steve
      end
    end
    i32.const 0))
