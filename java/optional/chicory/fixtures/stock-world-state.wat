(module
 (import "calcite_v1" "event_subscribe" (func $listen (param i64 i32 i32 i32) (result i32)))
 (import "calcite_v1" "world_by_name" (func $world (param i64 i32 i32 i32) (result i32)))
 (import "calcite_v1" "world_state" (func $state (param i64 i64 i32 i32) (result i32)))
 (import "calcite_v1" "world_game_rule" (func $rule (param i64 i64 i32 i32 i32 i32) (result i32)))
 (import "calcite_v1" "world_set_time" (func $time (param i64 i64 i32) (result i32)))
 (import "calcite_v1" "world_set_pvp" (func $pvp (param i64 i64 i32) (result i32)))
 (import "calcite_v1" "world_set_spawning" (func $spawn (param i64 i64 i32) (result i32)))
 (import "calcite_v1" "world_set_difficulty" (func $difficulty (param i64 i64 i32) (result i32)))
 (import "calcite_v1" "log" (func $log (param i64 i32 i32 i32) (result i32)))
 (import "calcite_v1" "invocation_input" (func $input (param i64 i32 i32) (result i32)))
 (memory (export "memory") 1 1)
 (global $calls (mut i32) (i32.const 0))
 (global $states (mut i32) (i32.const 0))
 (data (i32.const 256) "minecraft:overworld")
 (data (i32.const 288) "minecraft:the_nether")
 (data (i32.const 320) "minecraft:pvp")
 (data (i32.const 352) ":pvp")
 (data (i32.const 368) "almanac:pvp")
 (data (i32.const 384) "keepInventory")
 (data (i32.const 400) "state-notice")
 (data (i32.const 416) "rule-notice")
 (data (i32.const 432) "projected-state")
 (data (i32.const 448) "committed-state")
 (data (i32.const 464) "cause")
 (data (i32.const 472) "what")
 (data (i32.const 480) "before")
 (data (i32.const 488) "after")
 (data (i32.const 496) "world")
 (data (i32.const 504) "rule")
 ;; NBT network fields have exact type and unsigned big-endian name length.
 (func $field (param $len i32) (param $name i32) (param $n i32) (param $t i32) (result i32)
   (local $i i32) (local $j i32)
   i32.const 515 local.set $i
   (block $none (loop $scan
     local.get $i local.get $n i32.add i32.const 512 local.get $len i32.add i32.ge_u br_if $none
     local.get $i i32.const 3 i32.sub i32.load8_u local.get $t i32.eq
     local.get $i i32.const 2 i32.sub i32.load8_u i32.eqz i32.and
     local.get $i i32.const 1 i32.sub i32.load8_u local.get $n i32.eq i32.and
     if
       i32.const 0 local.set $j
       (block $miss (loop $name_loop
          local.get $i local.get $j i32.add i32.load8_u local.get $name local.get $j i32.add i32.load8_u i32.ne br_if $miss
          local.get $j i32.const 1 i32.add local.tee $j local.get $n i32.ne br_if $name_loop
          local.get $i local.get $n i32.add return))
     end
     local.get $i i32.const 1 i32.add local.set $i br $scan))
   unreachable)
 (func $be (param $at i32) (param $n i32) (result i64)
   (local $v i64)
   (loop $bytes
     local.get $v i64.const 8 i64.shl local.get $at i64.load8_u i64.or local.set $v
     local.get $at i32.const 1 i32.add local.set $at
     local.get $n i32.const 1 i32.sub local.tee $n br_if $bytes)
   local.get $v)
 (func (export "calcite_v1_plugin_abi") (result i32) i32.const 65559)
 (func (export "calcite_v1_on_load") (param $c i64) (result i32)
   local.get $c i64.const 0x0300000100000000 i32.const 64 i32.const 48 call $state i32.const -6 i32.ne if unreachable end
   local.get $c i32.const 39 i32.const 1 i32.const 0 call $listen if unreachable end
   local.get $c i32.const 80 i32.const 1 i32.const 8 call $listen if unreachable end
   local.get $c i32.const 81 i32.const 1 i32.const 16 call $listen)
 (func $read (param $c i64) (param $w i64)
    local.get $c local.get $w i32.const 64 i32.const 48 call $state i32.const 48 i32.ne if unreachable end
    local.get $c local.get $w i32.const 320 i32.const 13 i32.const 160 i32.const 16 call $rule i32.const 0 i32.lt_s if unreachable end)
 (func (export "calcite_v1_on_call") (param $c i64) (param $kind i32) (param $target i64) (param $len i32) (result i32)
   (local $w i64) (local $nether i64) (local $before i64) (local $after i64) (local $what i64) (local $str i32)
   local.get $c i32.const 256 i32.const 19 i32.const 32 call $world if unreachable end
   i32.const 32 i64.load local.set $w
   local.get $c i32.const 288 i32.const 20 i32.const 40 call $world if unreachable end
   i32.const 40 i64.load local.set $nether
   local.get $target i64.const 80 i64.eq if
      global.get $states i32.const 1 i32.add global.set $states
      local.get $c i32.const 512 i32.const 1024 call $input local.get $len i32.ne if unreachable end
      local.get $len i32.const 464 i32.const 5 i32.const 3 call $field i32.const 4 call $be i64.const 3 i64.ne if unreachable end
      local.get $len i32.const 496 i32.const 5 i32.const 4 call $field i32.const 8 call $be local.get $w i64.ne if unreachable end
      local.get $len i32.const 472 i32.const 4 i32.const 3 call $field i32.const 4 call $be local.set $what
      local.get $len i32.const 480 i32.const 6 i32.const 4 call $field i32.const 8 call $be local.set $before
      local.get $len i32.const 488 i32.const 5 i32.const 4 call $field i32.const 8 call $be local.set $after
      global.get $states i32.const 1 i32.eq if
        local.get $what i64.eqz i32.eqz if unreachable end
        local.get $before i64.const 48000 i64.ge_s if unreachable end
        local.get $after i64.const 48000 i64.ne if unreachable end
      end
      global.get $states i32.const 2 i32.eq if
        local.get $what i64.const 3 i64.ne local.get $before i64.const 1 i64.ne i32.or local.get $after i64.eqz i32.eqz i32.or if unreachable end
      end
      global.get $states i32.const 3 i32.eq if
        local.get $what i64.const 4 i64.ne local.get $before i64.const 1 i64.ne i32.or local.get $after i64.eqz i32.eqz i32.or if unreachable end
      end
      global.get $states i32.const 4 i32.eq if
        local.get $what i64.const 2 i64.ne local.get $before i64.const 2 i64.ne i32.or local.get $after i64.const 1 i64.ne i32.or if unreachable end
      end
      local.get $c local.get $w call $read
      local.get $c i32.const 2 i32.const 400 i32.const 12 call $log drop
      i32.const 0 return
   end
   local.get $target i64.const 81 i64.eq if
      local.get $c i32.const 512 i32.const 1024 call $input local.get $len i32.ne if unreachable end
      local.get $len i32.const 464 i32.const 5 i32.const 3 call $field i32.const 4 call $be i64.eqz i32.eqz if unreachable end
      local.get $len i32.const 504 i32.const 4 i32.const 8 call $field local.tee $str i32.const 2 call $be i64.const 27 i64.ne if unreachable end
      local.get $str i32.const 2 i32.add i32.load8_u i32.const 109 i32.ne if unreachable end
      local.get $len i32.const 480 i32.const 6 i32.const 8 call $field local.tee $str i32.const 2 call $be i64.const 1 i64.ne if unreachable end
      local.get $str i32.const 2 i32.add i32.load8_u i32.const 51 i32.ne if unreachable end
      local.get $len i32.const 488 i32.const 5 i32.const 8 call $field local.tee $str i32.const 2 call $be i64.const 1 i64.ne if unreachable end
      local.get $str i32.const 2 i32.add i32.load8_u i32.const 48 i32.ne if unreachable end
      local.get $c i32.const 2 i32.const 416 i32.const 11 call $log drop
      i32.const 0 return
   end
   local.get $target i64.const 39 i64.ne if unreachable end
   global.get $calls i32.const 1 i32.add global.set $calls
   local.get $c i64.const 0x0100000100000000 i32.const 64 i32.const 48 call $state i32.const -2 i32.ne if unreachable end
   local.get $c i64.const 0x0300000100009999 i32.const 64 i32.const 48 call $state i32.const -3 i32.ne if unreachable end
   local.get $c local.get $nether call $read
   i32.const 64 i64.load i64.eqz i32.eqz if unreachable end
   i32.const 88 i32.load if unreachable end
   i32.const 100 i32.load i32.const 16 i32.and i32.const 16 i32.ne if unreachable end
   local.get $c local.get $w call $read
   i32.const 88 i32.load i32.const 24000 i32.ne if unreachable end
   i32.const 80 i64.load i64.const 56 i64.shr_u i64.const 6 i64.ne if unreachable end
   local.get $c local.get $w i32.const 368 i32.const 11 i32.const 160 i32.const 16 call $rule i32.const -9 i32.ne if unreachable end
   local.get $c local.get $w i32.const 384 i32.const 13 i32.const 160 i32.const 16 call $rule i32.const -9 i32.ne if unreachable end
   global.get $calls i32.const 2 i32.le_u if
      ;; The first transaction intentionally fails; the second reads the unchanged world.
      i32.const 64 i64.load i64.const 48000 i64.ge_s if unreachable end
      i32.const 100 i32.load i32.const 128 i32.and i32.eqz if unreachable end
      local.get $c local.get $w i32.const 48000 call $time if unreachable end
      local.get $c local.get $w i32.const 0 call $pvp if unreachable end
      local.get $c local.get $w i32.const 0 call $spawn if unreachable end
      local.get $c local.get $w i32.const 1 call $difficulty if unreachable end
      local.get $c local.get $w call $read
      i32.const 64 i64.load i64.const 48000 i64.ne if unreachable end
      i32.const 72 i64.load i64.const 2 i64.ne if unreachable end
      ;; Native projection updates the clock, not the sampled moon phase.
      i32.const 92 i32.load i32.eqz i32.eqz if unreachable end
      i32.const 96 i32.load i32.const 1 i32.ne if unreachable end
      i32.const 100 i32.load i32.const 384 i32.and if unreachable end
      i32.const 160 i32.load i32.const 1936482662 i32.ne if unreachable end ;; "fals"
      local.get $c local.get $w i32.const 352 i32.const 4 i32.const 160 i32.const 16 call $rule i32.const 5 i32.ne if unreachable end
      local.get $c i32.const 2 i32.const 432 i32.const 15 call $log drop
      global.get $calls i32.const 1 i32.eq if i32.const -1 return end
   else
      global.get $calls i32.const 3 i32.eq if
         i32.const 64 i64.load i64.const 48000 i64.lt_s if unreachable end
         i32.const 92 i32.load i32.const 2 i32.ne if unreachable end
         global.get $states i32.const 4 i32.ne if unreachable end
         local.get $c i32.const 2 i32.const 448 i32.const 15 call $log drop
      end
   end
   i32.const 0)
)
