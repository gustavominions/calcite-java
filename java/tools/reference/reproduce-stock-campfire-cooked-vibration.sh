#!/usr/bin/env bash
# usage: bash reproduce-stock-campfire-cooked-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module cooked_campfire_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
pub struct SavedTags{slots:List<Tag?>,times:List<i32>,totals:List<i32>}
pub enum Tag{Compound(SavedTags),IntArray(List<i32>),Items(List<Tag?>),Item(i32)}
pub struct Facts{source:u32}
impl Facts{pub fn block(self,_s:u32)->u32{return self.source}}
pub struct Recipe{id:String,result:Tag}
pub struct Loot{cooking:List<Recipe>,items:i32}
pub struct SharedLoot{value:Loot}
pub struct EventSource{}
pub struct Level{tag:SavedTags,trace:List<String>=List<String>()}
impl Level{
    pub fn block_entity_tag(self,_x:i32,_y:i32,_z:i32)->Tag?{return some(Tag.Compound(self.tag.copy()))}
    pub fn world_loot(self)->SharedLoot?{
        if self.tag.slots.len()!=4{panic("bad fixture")}
        return some(SharedLoot{value:Loot{cooking:[Recipe{id:String("stock_cooked"),result:Tag.Item(2)}],items:1}})
    }
    pub fn recipe_hint(self,_x:i32,_y:i32,_z:i32)->String?{if self.tag.slots.len()!=4{panic("bad fixture")}
        return none
    }
    pub fn set_recipe_hint(mut self,_x:i32,_y:i32,_z:i32,key:String){if key!="stock_cooked"{panic("unexpected stock recipe")}
        self.trace.push(String("hint"))
    }
    pub fn warn(mut self,key:String){self.trace.push(key.copy())}
    pub fn enabled_features(self)->i32{return i32.wrap(self.tag.slots.len())}
    pub fn keep_block_entity_value(mut self,_x:i32,_y:i32,_z:i32,key:String,value:Tag){
        match value{
            Tag.Items(slots)=>{if key!="Items"{panic("unexpected key")}
                self.tag.slots=slots.copy();self.trace.push(String("items"))},
            Tag.IntArray(times)=>{if key!="CookingTimes"{panic("unexpected key")}
                self.tag.times=times.copy();self.trace.push(String("times"))},
            _=>panic("unexpected tag")
        }
    }
    pub fn send_block_updated(mut self,_x:i32,_y:i32,_z:i32){self.trace.push(String("block"))}
    pub fn touch_block_entity(mut self,_x:i32,_y:i32,_z:i32){self.trace.push(String("touch"))}
}
fn campfire_slots(tags:SavedTags)->List<Tag?>{return tags.slots.copy()}
fn four_ints(tags:SavedTags,key:String)->List<i32>{return if key=="CookingTimes"{tags.times.copy()}else{tags.totals.copy()}}
fn items_of(slots:List<Tag?>)->Tag{return Tag.Items(slots.copy())}
fn cached_cooking(_loot:Loot,kind:String,_stack:Tag?,_hint:String?)->usize?{if kind!="minecraft:campfire_cooking"{panic("unexpected kind")}
    return some(0usize)
}
fn template_created(items:i32,result:Tag,warned:mut List<String>)->Tag?{if items!=1 or result!=Tag.Item(2){warned.push(String("invalid"))}
    return some(result.copy())
}
fn is_item_enabled(result:Tag?,features:i32)->bool{return result!=none and features==4}
fn spill_stack(l:mut Level,_x:i32,_y:i32,_z:i32,result:Tag?){if result!=some(Tag.Item(2)){panic("wrong recipe result")}
    l.trace.push(String("spill"))
}
fn post(f:Facts,l:mut Level,event:String,x:f64,y:f64,z:f64,_source:EventSource,state:u32?) ! String{
    if event!="minecraft:block_change" or x!=6.5 or y!=6.5 or z!=8.5 or state!=some(f.source){panic("wrong campfire post")}
    l.trace.push(String("post"))
}
fn update_output_signal(f:Facts,l:mut Level,source:u32,_x:i32,_y:i32,_z:i32) ! String{
    if source!=f.source{panic("wrong source")}
    l.trace.push(String("analog"))
}
CALX
# Exact native full campfire ticker, concrete trace-only recipe/owner seam.
extract src/world/furnace.calx '/^pub fn campfire_tick</,/^}$/p' | sed '1s/^pub fn campfire_tick.*{/pub fn campfire_tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32,lit:bool) ! String{/'
cat <<'CALX'
pub fn main() ! String{
    for name in ["campfire","soul_campfire"]{for slot in 0..4usize{for time in [0,598,599]{
        var slots:List<Tag?>=[none,none,none,none];slots[slot]=some(Tag.Item(1))
        var times:List<i32>=[0,0,0,0];times[slot]=time;var totals:List<i32>=[0,0,0,0];totals[slot]=600
        var l=Level{tag:SavedTags{slots:slots,times:times,totals:totals}}
        let f=Facts{source:if name=="campfire"{1u32}else{2u32}}
        try campfire_tick(f,mut l,f.source,6,6,8,true)
        let trace=l.trace.join(",")
        let complete=time==599
        if l.tag.times[slot]!=time+1 or complete!=(l.tag.slots[slot]==none){panic("wrong cooking save")}
        if complete and trace!="hint,spill,items,block,post,times,items,touch,analog"{panic("wrong native completion order")}
        if not complete and trace!="times,touch,analog"{panic("wrong native non-completion order")}
        println("{name}|{slot}|{time}|{if complete{1}else{0}}")
    }}}
    let key=String("minecraft:block_change");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/cooked_campfire_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/cooked_campfire_fixture.calx -o fixture
./fixture
