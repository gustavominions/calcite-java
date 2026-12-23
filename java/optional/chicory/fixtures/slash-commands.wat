;; CAL-1635: register bare/namespaced slash roots through the actual ABI.
;; Each guest reply requires the host's exact registered path NBT prefix.
(module
  (import "calcite_v1" "command_register" (func $register (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "command_reply" (func $reply (param i64 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "\0a\09\00\04path\08\00\00\00\02\00\05/edit\00\03set\09\00\04args\0a\00\00\00\01\08\00\04name\00\04word\08\00\06parser\00\04word\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 98) "\0a\09\00\04path\08\00\00\00\02\00\05/edit\00\04undo\09\00\04args\0a\00\00\00\01\08\00\04name\00\04word\08\00\06parser\00\04word\00\08\00\05scope\00\06global\08\00\0apermission\00\00\00")
  (data (i32.const 197) "\0a\09\00\04path\08\00\00\00\01\00\04edit\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 260) "\0a\09\00\04path\08\00\00\00\01\00\05/wand\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 324) "\0a\09\00\04path\08\00\00\00\01\00\06/staff\09\00\04args\00\00\00\00\00\08\00\05scope\00\06global\08\00\0apermission\00\12slashfixture.staff\00")
  (data (i32.const 407) "\0a\09\00\04path\08\00\00\00\01\00\01/\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 467) "\0a\09\00\04path\08\00\00\00\01\00\06//edit\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 532) "\0a\09\00\04path\08\00\00\00\01\00\08edit/all\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 599) "\0a\09\00\04path\08\00\00\00\01\00\05edit/\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 663) "\0a\09\00\04path\08\00\00\00\02\00\04edit\00\04/set\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 732) "\0a\09\00\04path\08\00\00\00\01\00\05/Edit\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 796) "\0a\09\00\04path\08\00\00\00\02\00\05/edit\00\03set\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 865) "\0a\09\00\04path\08\00\00\00\01\00\08/suggest\09\00\04args\0a\00\00\00\01\08\00\04name\00\04word\08\00\06parser\00\04word\08\00\07suggest\00\0aask_server\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 983) "\0a\08\00\07command\00\05/edit\09\00\04path\08\00\00\00\02\00\05/edit\00\03set")
  (data (i32.const 1025) "\08\00\09/edit set")
  (data (i32.const 1037) "\0a\08\00\07command\00\05/edit\09\00\04path\08\00\00\00\02\00\05/edit\00\04undo")
  (data (i32.const 1080) "\08\00\0a/edit undo")
  (data (i32.const 1093) "\0a\08\00\07command\00\04edit\09\00\04path\08\00\00\00\01\00\04edit")
  (data (i32.const 1128) "\08\00\04edit")
  (data (i32.const 1135) "\0a\08\00\07command\00\05/wand\09\00\04path\08\00\00\00\01\00\05/wand")
  (data (i32.const 1172) "\08\00\05/wand")
  (data (i32.const 1180) "\0a\08\00\07command\00\06/staff\09\00\04path\08\00\00\00\01\00\06/staff")
  (data (i32.const 1219) "\08\00\06/staff")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 0 i32.const 98 i32.const 4096 call $register i32.const 0 i32.ne if unreachable end
    local.get $ctx i32.const 98 i32.const 99 i32.const 4096 call $register i32.const 0 i32.ne if unreachable end
    local.get $ctx i32.const 197 i32.const 63 i32.const 4096 call $register i32.const 0 i32.ne if unreachable end
    local.get $ctx i32.const 260 i32.const 64 i32.const 4096 call $register i32.const 0 i32.ne if unreachable end
    local.get $ctx i32.const 324 i32.const 83 i32.const 4096 call $register i32.const 0 i32.ne if unreachable end
    local.get $ctx i32.const 407 i32.const 60 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    local.get $ctx i32.const 467 i32.const 65 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    local.get $ctx i32.const 532 i32.const 67 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    local.get $ctx i32.const 599 i32.const 64 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    local.get $ctx i32.const 663 i32.const 69 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    local.get $ctx i32.const 732 i32.const 64 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    local.get $ctx i32.const 796 i32.const 69 i32.const 4096 call $register i32.const -12 i32.ne if unreachable end
    local.get $ctx i32.const 865 i32.const 118 i32.const 4096 call $register i32.const -14 i32.ne if unreachable end
    i32.const 0)
  (func $prefix (param $p i32) (param $n i32) (result i32)
    (local $i i32)
    block $miss
      loop $again
        local.get $i local.get $n i32.ge_u if i32.const 1 return end
        i32.const 8192 local.get $i i32.add i32.load8_u
        local.get $p local.get $i i32.add i32.load8_u i32.ne br_if $miss
        local.get $i i32.const 1 i32.add local.set $i
        br $again
      end
    end
    i32.const 0)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32) (param i64) (param $length i32) (result i32)
    local.get $kind i32.const 1 i32.ne if unreachable end
    local.get $length i32.const 4096 i32.gt_u if unreachable end
    local.get $ctx i32.const 8192 local.get $length call $input local.get $length i32.ne if unreachable end
    local.get $length i32.const 42 i32.ge_u if
      i32.const 983 i32.const 42 call $prefix if
        local.get $ctx i32.const 1025 i32.const 12 i32.const 0 call $reply return
      end
    end
    local.get $length i32.const 43 i32.ge_u if
      i32.const 1037 i32.const 43 call $prefix if
        local.get $ctx i32.const 1080 i32.const 13 i32.const 0 call $reply return
      end
    end
    local.get $length i32.const 35 i32.ge_u if
      i32.const 1093 i32.const 35 call $prefix if
        local.get $ctx i32.const 1128 i32.const 7 i32.const 0 call $reply return
      end
    end
    local.get $length i32.const 37 i32.ge_u if
      i32.const 1135 i32.const 37 call $prefix if
        local.get $ctx i32.const 1172 i32.const 8 i32.const 0 call $reply return
      end
    end
    local.get $length i32.const 39 i32.ge_u if
      i32.const 1180 i32.const 39 call $prefix if
        local.get $ctx i32.const 1219 i32.const 9 i32.const 0 call $reply return
      end
    end
    i32.const -19))
