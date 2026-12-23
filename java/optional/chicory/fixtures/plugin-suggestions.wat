;; CAL-1635: bounded guest suggestions using invocation_output only.
;; Assert the exact registered path, partial and argument on the wire.
(module
  (import "calcite_v1" "command_register" (func $reg (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_output" (func $out (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "command_reply" (func $reply (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "player_set_game_mode" (func $mode (param i64 i64 i32) (result i32)))
  (import "calcite_v1" "data_write" (func $write (param i64 i32 i64 i32 i32 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (data (i32.const 0) "\0a\09\00\04path\08\00\00\00\02\00\05/edit\00\04undo\09\00\04args\0a\00\00\00\01\08\00\04name\00\04word\08\00\06parser\00\04word\08\00\07suggest\00\0aask_server\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 121) "\0a\09\00\04path\08\00\00\00\02\00\05/edit\00\03set\09\00\04args\0a\00\00\00\02\08\00\04name\00\05count\08\00\06parser\00\07integer\0a\00\05props\03\00\03min\00\00\00\01\03\00\03max\00\00\00\09\00\00\08\00\04name\00\04word\08\00\06parser\00\04word\08\00\07suggest\00\0aask_server\00\08\00\05scope\00\06global\08\00\0apermission\00\00\00")
  (data (i32.const 303) "\0a\09\00\04path\08\00\00\00\01\00\06/staff\09\00\04args\0a\00\00\00\01\08\00\04name\00\04word\08\00\06parser\00\04word\08\00\07suggest\00\0aask_server\00\08\00\05scope\00\06region\08\00\0apermission\00\0dsuggest.staff\00")
  (data (i32.const 432) "\0a\09\00\04path\08\00\00\00\01\00\07/greedy\09\00\04args\0a\00\00\00\01\08\00\04name\00\04rest\08\00\06parser\00\0dgreedy_string\08\00\07suggest\00\0aask_server\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 558) "\0a\09\00\04path\08\00\00\00\01\00\07/quoted\09\00\04args\0a\00\00\00\02\08\00\04name\00\06quoted\08\00\06parser\00\0dquoted_string\00\08\00\04name\00\04word\08\00\06parser\00\04word\08\00\07suggest\00\0aask_server\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 715) "\0a\09\00\04path\08\00\00\00\01\00\04edit\09\00\04args\00\00\00\00\00\08\00\05scope\00\06region\08\00\0apermission\00\00\00")
  (data (i32.const 778) "\0a\00\07suggest")
  (data (i32.const 788) "\08\00\0bcommand ran")
  (data (i32.const 802) "\08\00\13must not reach chat")
  (data (i32.const 824) "\08\00\06sender\00\06player")
  (data (i32.const 841) "\0a\00\04args\00")
  (data (i32.const 849) "\09\00\04path\08\00\00\00\02\00\05/edit\00\04undo")
  (data (i32.const 874) "\08\00\03arg\00\04word")
  (data (i32.const 886) "\08\00\07partial\00\02un")
  (data (i32.const 900) "\09\08\00\00\00\04\00\09undo-more\00\02un\00\0aUndo-other\00\09undo-more")
  (data (i32.const 944) "\09\00\04path\08\00\00\00\02\00\05/edit\00\04undo")
  (data (i32.const 969) "\08\00\03arg\00\04word")
  (data (i32.const 981) "\08\00\07partial\00\04fail")
  (data (i32.const 997) "\09\08\00\00\00\01\00\09discarded")
  (data (i32.const 1014) "\09\00\04path\08\00\00\00\02\00\05/edit\00\03set")
  (data (i32.const 1038) "\08\00\03arg\00\04word")
  (data (i32.const 1050) "\08\00\07partial\00\02se")
  (data (i32.const 1064) "\09\08\00\00\00\01\00\08set-next")
  (data (i32.const 1080) "\09\00\04path\08\00\00\00\01\00\06/staff")
  (data (i32.const 1100) "\08\00\03arg\00\04word")
  (data (i32.const 1112) "\08\00\07partial\00\02st")
  (data (i32.const 1126) "\09\08\00\00\00\01\00\0astaff-next")
  (data (i32.const 1144) "\09\00\04path\08\00\00\00\01\00\07/greedy")
  (data (i32.const 1165) "\08\00\03arg\00\04rest")
  (data (i32.const 1177) "\08\00\07partial\00\06foo ba")
  (data (i32.const 1195) "\0a\03\00\04from\00\00\00\04\09\00\07options\08\00\00\00\03\00\03baz\00\02ba\00\03bar\00")
  (data (i32.const 1237) "\09\00\04path\08\00\00\00\01\00\07/quoted")
  (data (i32.const 1258) "\08\00\03arg\00\04word")
  (data (i32.const 1270) "\08\00\07partial\00\01t")
  (data (i32.const 1283) "\09\08\00\00\00\01\00\03two")
  (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65537)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 0 i32.const 121 i32.const 4096 call $reg i32.eqz if else unreachable end
    local.get $ctx i32.const 121 i32.const 182 i32.const 4096 call $reg i32.eqz if else unreachable end
    local.get $ctx i32.const 303 i32.const 129 i32.const 4096 call $reg i32.eqz if else unreachable end
    local.get $ctx i32.const 432 i32.const 126 i32.const 4096 call $reg i32.eqz if else unreachable end
    local.get $ctx i32.const 558 i32.const 157 i32.const 4096 call $reg i32.eqz if else unreachable end
    local.get $ctx i32.const 715 i32.const 63 i32.const 4096 call $reg i32.eqz if else unreachable end
    i32.const 0)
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
    local.get $kind i32.const 1 i32.ne if unreachable end
    local.get $len i32.const 4096 i32.gt_u if unreachable end
    local.get $ctx i32.const 8192 local.get $len call $input local.get $len i32.ne if unreachable end
    i32.const 778 i32.const 10 local.get $len call $has i32.eqz if
      local.get $ctx i32.const 788 i32.const 14 i32.const 0 call $reply return
    end
    i32.const 824 i32.const 17 local.get $len call $has i32.eqz if unreachable end
    i32.const 841 i32.const 8 local.get $len call $has i32.eqz if unreachable end
    local.get $ctx i32.const 802 i32.const 22 i32.const 0 call $reply i32.const -4 i32.ne if unreachable end
    local.get $ctx i64.const 0 i32.const 1 call $mode
    local.get $ctx i64.const 56 i64.shr_u i64.const 15 i64.and i32.wrap_i64 i32.const 2 i32.eq
    if (result i32) i32.const -5 else i32.const -4 end i32.ne if unreachable end
    local.get $ctx i32.const 0 i64.const 0 i32.const 0 i32.const 0 i32.const 1 i32.const 1 i32.const 1
    call $write i32.const -4 i32.ne if unreachable end
    i32.const 849 i32.const 25 local.get $len call $has i32.const 874 i32.const 12 local.get $len call $has i32.const 886 i32.const 14 local.get $len call $has i32.and i32.and if
      local.get $ctx i32.const 900 i32.const 44 call $out i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 944 i32.const 25 local.get $len call $has i32.const 969 i32.const 12 local.get $len call $has i32.const 981 i32.const 16 local.get $len call $has i32.and i32.and if
      local.get $ctx i32.const 997 i32.const 17 call $out i32.eqz if else unreachable end
      i32.const -1 return
    end
    i32.const 1014 i32.const 24 local.get $len call $has i32.const 1038 i32.const 12 local.get $len call $has i32.const 1050 i32.const 14 local.get $len call $has i32.and i32.and if
      local.get $ctx i32.const 1064 i32.const 16 call $out i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 1080 i32.const 20 local.get $len call $has i32.const 1100 i32.const 12 local.get $len call $has i32.const 1112 i32.const 14 local.get $len call $has i32.and i32.and if
      local.get $ctx i32.const 1126 i32.const 18 call $out i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 1144 i32.const 21 local.get $len call $has i32.const 1165 i32.const 12 local.get $len call $has i32.const 1177 i32.const 18 local.get $len call $has i32.and i32.and if
      local.get $ctx i32.const 1195 i32.const 42 call $out i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const 1237 i32.const 21 local.get $len call $has i32.const 1258 i32.const 12 local.get $len call $has i32.const 1270 i32.const 13 local.get $len call $has i32.and i32.and if
      local.get $ctx i32.const 1283 i32.const 11 call $out i32.eqz if else unreachable end
      i32.const 0 return
    end
    i32.const -19))
