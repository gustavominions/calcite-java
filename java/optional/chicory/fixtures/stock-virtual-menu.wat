;; Explicit trusted stock-menu fixture: no network/file imports, no external authority.
(module
  (import "calcite_v1" "event_subscribe" (func $sub (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
  (import "calcite_v1" "event_cancel" (func $cancel (param i64 i32) (result i32)))
  (import "calcite_v1" "player_by_name" (func $byname (param i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "id_resolve" (func $resolve (param i64 i32 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_open_virtual" (func $open (param i64 i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_track_virtual" (func $track (param i64 i64 i64 i32) (result i32)))
  (import "calcite_v1" "inventory_set_virtual_interactive" (func $masks (param i64 i64 i64 i64) (result i32)))
  (import "calcite_v1" "inventory_set" (func $set (param i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_size" (func $size (param i64 i64) (result i32)))
  (import "calcite_v1" "inventory_get" (func $get (param i64 i64 i32 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_edit_virtual" (func $edit (param i64 i64 i64 i32) (result i32)))
  (import "calcite_v1" "inventory_set_virtual_title" (func $title (param i64 i64 i32 i32) (result i32)))
  (import "calcite_v1" "inventory_close_virtual" (func $close (param i64 i64 i64) (result i32)))
  (import "calcite_v1" "log" (func $log (param i64 i32 i32 i32) (result i32)))
  (memory (export "memory") 1 1)
  (global $opened (mut i32) (i32.const 0))
  (global $clicks (mut i32) (i32.const 0))
  (global $bplayer (mut i64) (i64.const 0)) (global $bview (mut i64) (i64.const 0)) (global $bhandle (mut i64) (i64.const 0))
  (data (i32.const 0) "minecraft:generic_9x1")
  (data (i32.const 32) "\08\00\05vault")
  (data (i32.const 48) "\08\00\0cedited vault")
  (data (i32.const 72) "\0a\08\00\02id\00\0fminecraft:stone\03\00\05count\00\00\00\07\00")
  (data (i32.const 128) "player") (data (i32.const 144) "phase") (data (i32.const 160) "inventory") (data (i32.const 176) "view")
  (data (i32.const 192) "menu-opened") (data (i32.const 208) "menu-closed")
  (data (i32.const 224) "Steve") (data (i32.const 240) "key")
  (data (i32.const 256) "\0a\08\00\02id\00\0fminecraft:stone\03\00\05count\00\00\00\05\00")
  (data (i32.const 304) "\0a\08\00\02id\00\0fminecraft:stone\03\00\05count\00\00\00\02\00")
  (data (i32.const 352) "\0a\08\00\02\69\64\00\11\6d\69\6e\65\63\72\61\66\74\3a\64\69\61\6d\6f\6e\64\03\00\05\63\6f\75\6e\74\00\00\00\01\00")
  (data (i32.const 400) "\0a\08\00\02\69\64\00\11\6d\69\6e\65\63\72\61\66\74\3a\65\6d\65\72\61\6c\64\03\00\05\63\6f\75\6e\74\00\00\00\01\00")
  (data (i32.const 448) "\0a\08\00\02\69\64\00\0e\6d\69\6e\65\63\72\61\66\74\3a\62\6f\6e\65\03\00\05\63\6f\75\6e\74\00\00\00\01\00")
  (data (i32.const 1024) "\69\64")
  (data (i32.const 1040) "\73\6c\6f\74")
  (data (i32.const 1056) "\61\63\74\69\6f\6e")
  (data (i32.const 1072) "\08\00\09\64\72\6f\70\20\65\64\69\74")
  (data (i32.const 1104) "\64\72\6f\70\2d\63\61\6e\63\65\6c\6c\65\64")
  (data (i32.const 1120) "\64\72\6f\70\2d\65\64\69\74\65\64")
  (data (i32.const 1136) "\64\72\6f\70\2d\63\6c\6f\73\65\64")
  (data (i32.const 1152) "minecraft:anvil")
  (data (i32.const 1184) "\0a\08\00\02id\00\0fminecraft:stone\03\00\05count\00\00\00\01\00")
  (data (i32.const 1232) "anvil-closed")
  (func (export "calcite_v1_plugin_abi") (result i32) (i32.const 65561))
  (func $ok (param $status i32) local.get $status i32.const 0 i32.ne if unreachable end)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 11 i32.const 1 i32.const 512 call $sub call $ok
    local.get $ctx i32.const 61 i32.const 1 i32.const 512 call $sub call $ok
    local.get $ctx i32.const 16 i32.const 1 i32.const 512 call $sub call $ok
    i32.const 0)
  ;; Find the exact NBT field name in the bounded fixture frame.
  (func $field (param $which i32) (param $len i32) (param $end i32) (result i32)
    (local $i i32) (local $j i32)
    i32.const 4098 local.set $i
    block $miss loop $outer
      local.get $i local.get $len i32.add i32.const 4 i32.add local.get $end i32.ge_u br_if $miss
      local.get $i i32.const 2 i32.sub i32.load8_u i32.eqz
      local.get $i i32.const 1 i32.sub i32.load8_u local.get $len i32.eq i32.and
      if
        i32.const 0 local.set $j
        block $different loop $compare
          local.get $j local.get $len i32.eq if local.get $i local.get $len i32.add return end
          local.get $i local.get $j i32.add i32.load8_u local.get $which local.get $j i32.add i32.load8_u i32.ne br_if $different
          local.get $j i32.const 1 i32.add local.set $j br $compare
        end end
      end
      local.get $i i32.const 1 i32.add local.set $i br $outer
    end end unreachable)
  (func $long (param $p i32) (result i64)
    (local $v i64) (local $i i32)
    loop $bytes local.get $v i64.const 8 i64.shl local.get $p local.get $i i32.add i64.load8_u i64.or local.set $v
      local.get $i i32.const 1 i32.add local.tee $i i32.const 8 i32.lt_u br_if $bytes end local.get $v)
  (func (export "calcite_v1_on_call") (param $ctx i64) (param $kind i32) (param $target i64) (param $length i32) (result i32)
    (local $player i64) (local $inv i64) (local $view i64) (local $phase i32) (local $end i32)
    local.get $length i32.const 4096 i32.gt_u if unreachable end
    local.get $ctx i32.const 4096 local.get $length call $input local.get $length i32.ne if unreachable end
    local.get $length i32.const 4096 i32.add local.set $end
    local.get $target i64.const 11 i64.eq if
      global.get $opened if
        i32.const 128 i32.const 6 local.get $end call $field call $long local.set $player
        global.get $opened i32.const 1 i32.eq if
          local.get $ctx i32.const 12 i32.const 0 i32.const 21 i32.const 512 call $resolve call $ok
          local.get $ctx local.get $player i32.const 512 i64.load i32.const 32 i32.const 8 i32.const 520 call $open call $ok
          i32.const 520 i64.load local.set $inv
          local.get $ctx local.get $inv i64.const 79 i32.const 528 call $track call $ok
          local.get $ctx local.get $inv i64.const 0 i64.const 1 call $masks call $ok
          local.get $ctx local.get $inv i32.const 0 i32.const 72 i32.const 36 call $set call $ok
          i32.const 2 global.set $opened
          local.get $ctx i32.const 1 call $cancel return
        end
        global.get $opened i32.const 2 i32.eq if
          local.get $ctx i32.const 12 i32.const 1152 i32.const 15 i32.const 512 call $resolve call $ok
          local.get $ctx local.get $player i32.const 512 i64.load i32.const 32 i32.const 8 i32.const 520 call $open call $ok
          i32.const 520 i64.load local.set $inv
          local.get $ctx local.get $inv i64.const 1 i64.const 1 call $masks i32.const -12 i32.ne if unreachable end
          local.get $ctx local.get $inv i64.const 80 i32.const 528 call $track call $ok
          local.get $ctx local.get $inv i64.const 1 i64.const 1 call $masks i32.const -4 i32.ne if unreachable end
          local.get $ctx local.get $inv i32.const 0 i32.const 1184 i32.const 36 call $set call $ok
          i32.const 3 global.set $opened
          local.get $ctx i32.const 1 call $cancel return
        end
        i32.const 0 return
      end
      i32.const 128 i32.const 6 local.get $end call $field call $long local.set $player
      local.get $ctx i32.const 12 i32.const 0 i32.const 21 i32.const 512 call $resolve call $ok
      local.get $ctx local.get $player i32.const 512 i64.load i32.const 32 i32.const 8 i32.const 520 call $open call $ok
      i32.const 520 i64.load local.set $inv
      local.get $ctx local.get $inv i64.const 77 i32.const 528 call $track call $ok
      local.get $ctx local.get $inv i64.const 2 i64.const 5 call $masks call $ok
      local.get $ctx local.get $inv i32.const 0 i32.const 72 i32.const 36 call $set call $ok
      local.get $ctx local.get $inv i32.const 2 i32.const 448 i32.const 35 call $set call $ok
      local.get $ctx local.get $inv call $size i32.const 9 i32.ne if unreachable end
      ;; Same successful invocation opens a second already admitted same-region player.
      local.get $ctx i32.const 224 i32.const 5 i32.const 544 call $byname call $ok
      i32.const 544 i64.load global.set $bplayer
      local.get $ctx global.get $bplayer i32.const 512 i64.load i32.const 32 i32.const 8 i32.const 552 call $open call $ok
      i32.const 552 i64.load global.set $bhandle
      local.get $ctx global.get $bhandle i64.const 78 i32.const 560 call $track call $ok
      i32.const 560 i64.load global.set $bview
      local.get $ctx global.get $bhandle i64.const 2 i64.const 53 call $masks call $ok
      local.get $ctx global.get $bhandle i32.const 0 i32.const 72 i32.const 36 call $set call $ok
      local.get $ctx global.get $bhandle i32.const 2 i32.const 256 i32.const 36 call $set call $ok
      local.get $ctx global.get $bhandle i32.const 3 i32.const 304 i32.const 36 call $set call $ok
      local.get $ctx global.get $bhandle i32.const 4 i32.const 352 i32.const 38 call $set call $ok
      local.get $ctx global.get $bhandle i32.const 5 i32.const 400 i32.const 38 call $set call $ok
      i32.const 1 global.set $opened
      local.get $ctx i32.const 1 call $cancel return
    end
    local.get $target i64.const 16 i64.eq if
      ;; item_drop happens against the unchanged window before its physical effect.
      i32.const 1024 i32.const 2 local.get $end call $field i32.const 12 i32.add i32.load8_u local.set $phase
      local.get $phase i32.const 100 i32.eq if ;; diamond: explicit event veto
        local.get $ctx i32.const 2 i32.const 1104 i32.const 14 call $log call $ok
        local.get $ctx i32.const 1 call $cancel return
      end
      local.get $phase i32.const 101 i32.eq if ;; emerald: edit current view, invalidating original throw
        local.get $ctx global.get $bplayer global.get $bview i32.const 568 call $edit call $ok
        local.get $ctx i32.const 568 i64.load i32.const 1072 i32.const 12 call $title call $ok
        local.get $ctx i32.const 2 i32.const 1120 i32.const 11 call $log return
      end
      local.get $phase i32.const 98 i32.eq if ;; bone: close actual A view, invalidating original throw
        i32.const 128 i32.const 6 local.get $end call $field call $long local.set $player
        local.get $ctx local.get $player i32.const 528 i64.load call $close call $ok
        local.get $ctx i32.const 2 i32.const 1136 i32.const 11 call $log return
      end
      i32.const 0 return
    end
    local.get $target i64.const 61 i64.ne if unreachable end
    i32.const 144 i32.const 5 local.get $end call $field i32.const 3 i32.add i32.load8_u local.set $phase
    local.get $phase i32.eqz if local.get $ctx i32.const 2 i32.const 192 i32.const 11 call $log return end
    local.get $phase i32.const 1 i32.eq if
      i32.const 160 i32.const 9 local.get $end call $field call $long local.set $inv
      i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 80 i64.eq if
        local.get $ctx local.get $inv call $size i32.const 39 i32.ne if unreachable end
        local.get $ctx local.get $inv i32.const 0 i32.const 600 i32.const 100 call $get i32.const 36 i32.ne if unreachable end
        i32.const 612 i32.load8_u i32.const 1 i32.ne if unreachable end
        i32.const 0 return
      end
      local.get $ctx local.get $inv call $size i32.const 45 i32.ne if unreachable end
      local.get $ctx local.get $inv i32.const 0 i32.const 600 i32.const 100 call $get i32.const 0 i32.le_s if unreachable end
      local.get $ctx local.get $inv i32.const 0 i32.const 0 i32.const 0 call $set i32.const -10 i32.ne if unreachable end
      ;; An explicit veto/edit/close must never emit a virtual_menu click notification.
      i32.const 1056 i32.const 6 local.get $end call $field i32.const 3 i32.add i32.load8_u i32.const 4 i32.eq if
        i32.const 1040 i32.const 4 local.get $end call $field i32.const 3 i32.add i32.load8_u local.set $phase
        i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 78 i64.eq if
          local.get $phase i32.const 4 i32.eq local.get $phase i32.const 5 i32.eq i32.or if unreachable end
        else local.get $phase i32.const 2 i32.eq if unreachable end end
      end
      i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 79 i64.eq if i32.const 0 return end
      ;; B's handled bad write poisons its entire attempted edit, not its prior top.
      i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 78 i64.eq if
        local.get $ctx global.get $bhandle call $size i32.const -3 i32.ne if unreachable end
        local.get $ctx global.get $bplayer global.get $bview i32.const 568 call $edit call $ok
        local.get $ctx i32.const 568 i64.load i32.const 48 i32.const 15 call $title call $ok
        local.get $ctx i32.const 568 i64.load i32.const 9 i32.const 0 i32.const 0 call $set i32.const -1 i32.ne if unreachable end
        i32.const 0 return
      end
      global.get $clicks i32.const 1 i32.add global.set $clicks
      i32.const 128 i32.const 6 local.get $end call $field call $long local.set $player
      i32.const 176 i32.const 4 local.get $end call $field call $long local.set $view
      global.get $clicks i32.const 1 i32.eq if
        local.get $ctx local.get $player local.get $view i32.const 536 call $edit call $ok
        local.get $ctx i32.const 536 i64.load i32.const 48 i32.const 15 call $title call $ok
        ;; Simultaneous distinct-view edit and close; duplicate pending operation conflicts.
        local.get $ctx global.get $bplayer global.get $bview call $close call $ok
        local.get $ctx global.get $bplayer global.get $bview call $close i32.const -12 i32.ne if unreachable end
      end
      i32.const 0 return
    end
    local.get $phase i32.const 2 i32.eq if
      i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 80 i64.eq if
        local.get $ctx i32.const 2 i32.const 1232 i32.const 12 call $log return
      end
      i32.const 160 i32.const 9 local.get $end call $field call $long local.set $inv
      local.get $ctx local.get $inv call $size i32.const 9 i32.ne if unreachable end
      ;; Final plugin-owned top is the post-transaction source, not the sent prediction.
      local.get $ctx local.get $inv i32.const 0 i32.const 600 i32.const 100 call $get i32.const 36 i32.ne if unreachable end
      i32.const 612 i32.load8_u i32.const 3 i32.ne if unreachable end
      i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 79 i64.eq if
        local.get $ctx i32.const 2 i32.const 208 i32.const 11 call $log return
      end
      i32.const 240 i32.const 3 local.get $end call $field call $long i64.const 78 i64.eq if
        local.get $ctx local.get $inv i32.const 2 i32.const 600 i32.const 100 call $get i32.const 0 i32.ne if unreachable end
        local.get $ctx local.get $inv i32.const 3 i32.const 600 i32.const 100 call $get i32.const 36 i32.ne if unreachable end
        i32.const 612 i32.load8_u i32.const 2 i32.ne if unreachable end
        local.get $ctx local.get $inv i32.const 4 i32.const 600 i32.const 100 call $get i32.const 38 i32.ne if unreachable end
        i32.const 612 i32.load8_u i32.const 1 i32.ne if unreachable end
        local.get $ctx local.get $inv i32.const 5 i32.const 600 i32.const 100 call $get i32.const 38 i32.ne if unreachable end
        i32.const 612 i32.load8_u i32.const 1 i32.ne if unreachable end
      else
        local.get $ctx local.get $inv i32.const 1 i32.const 600 i32.const 100 call $get i32.const 36 i32.ne if unreachable end
        i32.const 612 i32.load8_u i32.const 1 i32.ne if unreachable end
        local.get $ctx local.get $inv i32.const 2 i32.const 600 i32.const 100 call $get i32.const 35 i32.ne if unreachable end
        i32.const 612 i32.load8_u i32.const 1 i32.ne if unreachable end
      end
      local.get $ctx i32.const 2 i32.const 208 i32.const 11 call $log return
    end unreachable))
