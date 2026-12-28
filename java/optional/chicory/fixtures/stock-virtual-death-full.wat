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

  (data (i32.const 0) "minecraft:generic_9x1")
  (data (i32.const 32) "\08\00\05vault")
  (data (i32.const 128) "player") (data (i32.const 144) "phase") (data (i32.const 160) "inventory")
  (data (i32.const 176) "Alex") (data (i32.const 192) "Steve") (data (i32.const 208) "key")
  (data (i32.const 224) "stone-gone") (data (i32.const 240) "dirt-gone")
  (data (i32.const 256) "death-menu-open")
  (data (i32.const 320) "\0a\03\00\05\63\6f\75\6e\74\00\00\00\01\08\00\02\69\64\00\0f\6d\69\6e\65\63\72\61\66\74\3a\73\74\6f\6e\65\00")
  (data (i32.const 384) "\0a\03\00\05\63\6f\75\6e\74\00\00\00\01\08\00\02\69\64\00\0e\6d\69\6e\65\63\72\61\66\74\3a\64\69\72\74\00")
  (data (i32.const 448) "\0a\03\00\05count\00\00\00\04\08\00\02id\00\0eminecraft:dirt\00")
  (func (export "calcite_v1_plugin_abi") (result i32) (i32.const 65561))
  (func $ok (param $status i32) local.get $status i32.const 0 i32.ne if unreachable end)
  (func (export "calcite_v1_on_load") (param $ctx i64) (result i32)
    local.get $ctx i32.const 11 i32.const 1 i32.const 512 call $sub call $ok
    local.get $ctx i32.const 61 i32.const 1 i32.const 512 call $sub call $ok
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
   (local $player i64) (local $inv i64) (local $phase i32) (local $end i32) (local $key i64)
   (local $i i32) (local $expected i32) (local $n i32)
   local.get $length i32.const 4096 i32.gt_u if unreachable end
   local.get $ctx i32.const 4096 local.get $length call $input local.get $length i32.ne if unreachable end
   local.get $length i32.const 4096 i32.add local.set $end
   local.get $target i64.const 11 i64.eq if
     i32.const 128 i32.const 6 local.get $end call $field call $long local.set $player
     local.get $ctx i32.const 176 i32.const 4 i32.const 544 call $byname call $ok
     local.get $player i32.const 544 i64.load i64.eq
     if i64.const 90 local.set $key else i64.const 91 local.set $key end
     local.get $ctx i32.const 12 i32.const 0 i32.const 21 i32.const 512 call $resolve call $ok
     local.get $ctx local.get $player i32.const 512 i64.load i32.const 32 i32.const 8 i32.const 520 call $open call $ok
     i32.const 520 i64.load local.set $inv
     local.get $ctx local.get $inv local.get $key i32.const 528 call $track call $ok
     local.get $ctx local.get $inv i64.const 1 i64.const 1 call $masks call $ok
     local.get $ctx local.get $inv i32.const 0 i32.const 448 i32.const 35 call $set call $ok
     local.get $ctx i32.const 1 call $cancel return
   end
   local.get $target i64.const 61 i64.ne if unreachable end
   i32.const 144 i32.const 5 local.get $end call $field i32.const 3 i32.add i32.load8_u local.set $phase
   local.get $phase i32.eqz if local.get $ctx i32.const 2 i32.const 256 i32.const 15 call $log return end
   local.get $phase i32.const 1 i32.eq if i32.const 0 return end
   local.get $phase i32.const 2 i32.ne if unreachable end
   i32.const 208 i32.const 3 local.get $end call $field call $long local.set $key
   i32.const 160 i32.const 9 local.get $end call $field call $long local.set $inv
   local.get $ctx local.get $inv call $size i32.const 9 i32.ne if unreachable end
   local.get $key i64.const 90 i64.eq if
     ;; A gone event may not re-resolve the dead player by name.
     local.get $ctx i32.const 176 i32.const 4 i32.const 544 call $byname i32.const -9 i32.ne if unreachable end
     i32.const 320 local.set $expected i32.const 36 local.set $n
   else
     local.get $key i64.const 91 i64.ne if unreachable end
     local.get $ctx i32.const 192 i32.const 5 i32.const 544 call $byname i32.const -9 i32.ne if unreachable end
     i32.const 384 local.set $expected i32.const 35 local.set $n
   end
   local.get $ctx local.get $inv i32.const 0 i32.const 600 i32.const 100 call $get local.get $n i32.ne if unreachable end
   loop $compare
      i32.const 600 local.get $i i32.add i32.load8_u local.get $expected local.get $i i32.add i32.load8_u i32.ne if unreachable end
      local.get $i i32.const 1 i32.add local.tee $i local.get $n i32.lt_u br_if $compare
   end
   local.get $key i64.const 90 i64.eq if
     local.get $ctx i32.const 2 i32.const 224 i32.const 10 call $log return
   end
   local.get $ctx i32.const 2 i32.const 240 i32.const 9 call $log))
