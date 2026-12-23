;; CAL-1635: actual ABI event 11, no command or console capability.
(module
  (import "calcite_v1" "event_subscribe" (func $sub (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "event_set_field" (func $set (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "command")
  (data (i32.const 7) "player")
  (data (i32.const 13) "\04\00\00\00\00\00\00\00\00")
  (data (i32.const 22) "\03\00\00\00\01")
  (data (i32.const 27) "\08\00\07command\00\12/edit set original")
  (data (i32.const 57) "\08\00\14/edit undo rewritten")
  (data (i32.const 80) "\08\00\07command\00\11/edit set foreign")
  (data (i32.const 109) "\08\00\0c/say foreign")
  (data (i32.const 124) "\08\00\07command\00\0f/edit set empty")
  (data (i32.const 151) "\08\00\01 ")
  (data (i32.const 155) "\08\00\07command\00\11/edit set illegal")
  (data (i32.const 184) "\08\00\01\0a")
  (data (i32.const 188) "\08\00\07command\00\12/edit set rollback")
  (data (i32.const 218) "\08\00\15/edit undo rolledback")
  (data (i32.const 242) "\08\00\07command\00\11/edit set private")
  (data (i32.const 271) "\08\00\06/staff")
  (data (i32.const 280) "\08\00\07command\00\0f/edit set stock")
  (data (i32.const 307) "\08\00\0dfixture stock")
  (data (i32.const 323) "\08\00\07command\00\13/edit set cancelled")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 11 i32.const 1 i32.const 4096 call $sub)
  ;; NBT compounds are unordered: look for the complete command tag and its exact value.
  (func $has (param $p i32) (param $n i32) (param $len i32) (result i32)
    (local $off i32) (local $j i32)
    block $end
      loop $outer
        local.get $off local.get $n i32.add local.get $len i32.gt_u br_if $end
        i32.const 0 local.set $j
        block $miss
          loop $inner
            local.get $j local.get $n i32.ge_u if i32.const 1 return end
            i32.const 8192 local.get $off i32.add local.get $j i32.add i32.load8_u
            local.get $p local.get $j i32.add i32.load8_u i32.ne br_if $miss
            local.get $j i32.const 1 i32.add local.set $j
            br $inner
          end
        end
        local.get $off i32.const 1 i32.add local.set $off
        br $outer
      end
    end
    i32.const 0)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32) (param i64) (param $len i32) (result i32)
    local.get $kind i32.eqz if else unreachable end
    local.get $len i32.const 4096 i32.gt_u if unreachable end
    local.get $ctx i32.const 8192 local.get $len call $input local.get $len i32.ne if unreachable end
    local.get $ctx i32.const 7 i32.const 6 i32.const 13 i32.const 9 call $set i32.const -10 i32.ne if unreachable end
    local.get $ctx i32.const 0 i32.const 7 i32.const 22 i32.const 5 call $set i32.const -1 i32.ne if unreachable end
    i32.const 323 i32.const 31 local.get $len call $has if local.get $ctx i32.const 1 call $cancel return end
    i32.const 27 i32.const 30 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 57 i32.const 23 call $set i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 80 i32.const 29 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 109 i32.const 15 call $set i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 124 i32.const 27 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 151 i32.const 4 call $set i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 155 i32.const 29 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 184 i32.const 4 call $set i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 188 i32.const 30 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 218 i32.const 24 call $set i32.eqz if else unreachable end
      i32.const -1 return
    end
    i32.const 242 i32.const 29 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 271 i32.const 9 call $set i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 280 i32.const 27 local.get $len call $has if
      local.get $ctx i32.const 0 i32.const 7 i32.const 307 i32.const 16 call $set i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 0))
