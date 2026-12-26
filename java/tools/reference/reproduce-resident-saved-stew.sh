#!/usr/bin/env bash
# usage: bash reproduce-resident-saved-stew.sh <pinned calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
# Import the native codec directly, not a handwritten approximation.
# The isolated source tree has no server target or native C sources.
[[ $(git -C "$repo" rev-parse HEAD) == "$revision" ]]
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for p in "$repo/src/"*; do ln -s "$p" "$work/src/$(basename "$p")"; done
cat > "$work/src/stew_fixture.calx" <<'CALX'
module stew_fixture
import registry.codecs.{saved_stew_effects}
import registry.builtin.{builtin_names,builtin_entries}
import nbt.snbt.{parse}
import nbt.tag.{Tag}

fn hex(bytes:List<u8>)->String{
    let digits="0123456789abcdef"
    var text=String()
    for b in bytes{
        text.push_str(digits[usize(b/16)..usize(b/16)+1])
        text.push_str(digits[usize(b%16)..usize(b%16)+1])
    }
    return text
}
fn report(name:String,input:String,tag:Tag){
    let got=saved_stew_effects(tag)
    let serialized=if let x=got{x.to_snbt()}else{String("~")}
    var bytes=List<u8>()
    if let x=got{
        match x.write_any(mut bytes){ok=>{},err(e)=>panic("native NBT: {e}")}
    }
    println("{name}|{input}|{serialized}|{if got==none{String("~")}else{hex(bytes)}}")
}
fn make_entry(id:String,duration:Tag)->Tag{
    var f=JavaHashMap<String,Tag>()
    f.insert(String("id"),Tag.Str(id.copy()))
    f.insert(String("duration"),duration.copy())
    return Tag.Compound(f)
}
pub fn main(){
    let cases:List<(str,str)>=[
        ("nonlist_string",#""bad""#),
        ("nonlist_map",#"{id:"fire_resistance",duration:60}"#),
        ("empty_list","[]"),
        ("empty_byte_array","[B;]"),
        ("empty_int_array","[I;]"),
        ("empty_long_array","[L;]"),
        ("byte_array","[B;1b]"),
        ("int_array","[I;1]"),
        ("long_array","[L;1L]"),
        ("all_invalid_missing_id",#"[{}]"#),
        ("all_invalid_unknown",#"[{id:"unknown"}]"#),
        ("canonical",#"[{id:"minecraft:fire_resistance",duration:60}]"#),
        ("alias_short",#"[{id:":fire_resistance",duration:60s,ignored:1}]"#),
        ("alias_byte",#"[{id:"saturation",duration:7b}]"#),
        ("float_trunc",#"[{id:"fire_resistance",duration:60.9f}]"#),
        ("long_wrap",#"[{id:"fire_resistance",duration:4294967356L}]"#),
        ("lenient_string",#"[{id:"fire_resistance",duration:"60"}]"#),
        ("lenient_compound",#"[{id:"fire_resistance",duration:{}}]"#),
        ("omit_explicit_default",#"[{id:"fire_resistance",duration:160}]"#),
        ("implicit_default",#"[{id:"minecraft:fire_resistance"}]"#),
        ("negative_fraction",#"[{id:"speed",duration:-1.9d}]"#),
        ("negative_float",#"[{id:"speed",duration:-1.9f}]"#),
        ("positive_saturation",#"[{id:"speed",duration:3.4E38f}]"#),
        ("negative_saturation",#"[{id:"speed",duration:-1.0e300d}]"#),
        ("long_negative_wrap",#"[{id:"speed",duration:2147483648L}]"#),
        ("long_default_wrap",#"[{id:"speed",duration:4294967456L}]"#),
        ("mixed_partial",#"[1,"junk",{id:"fire_resistance",duration:60},{id:"bad"}]"#),
        ("compound_partial_one",#"[{id:"bad"},{id:":fire_resistance",duration:60,unknown:1},{}]"#),
        ("multiple_valid",#"[{id:"speed",duration:{}},{id:"fire_resistance",duration:60}]"#),
        ("duplicate_valid",#"[{id:"saturation",duration:7},{id:"saturation",duration:7}]"#),
        ("invalid_namespace_case",#"[{id:"Minecraft:speed"},{id:"other:fire_resistance"},{id:"minecraft:bad!"}]"#),
        ("id_wrong_type",#"[{id:1},{duration:60}]"#),
        ("full_registry_last",#"[{id:"freezing",duration:-5},{id:"breath_of_the_nautilus",duration:10}]"#),
        ("zero_duration",#"[{id:"speed",duration:0}]"#),
        ("minus_zero",#"[{id:"speed",duration:-0.0d}]"#)
    ]
    report(String("absent"),String("~"),Tag.End)
    for (name,input) in cases{
        let tag=match parse(String(input)){ok(x)=>x,err(e)=>panic("fixture {name}: {e}")}
        report(String(name),String(input),tag)
    }
    let specials:List<(str,Tag)>=[
        ("float_nan",Tag.Float(f32.from_bits(0x7fc00000u32))),
        ("float_pos_inf",Tag.Float(f32.from_bits(0x7f800000u32))),
        ("float_neg_inf",Tag.Float(f32.from_bits(0xff800000u32))),
        ("double_nan",Tag.Double(f64.from_bits(0x7ff8000000000000u64))),
        ("double_pos_inf",Tag.Double(f64.from_bits(0x7ff0000000000000u64))),
        ("double_neg_inf",Tag.Double(f64.from_bits(0xfff0000000000000u64)))
    ]
    for (name,number) in specials{
        report(String(name),"@{name}",Tag.List([make_entry(String("speed"),number)]))
    }
    // Native binary ListTag unwrapping yields the inner compound.
    // The Java physical fixture stores one empty-key wrapper on disk.
    let wrapped=Tag.List([make_entry(String("fire_resistance"),Tag.Int(60))])
    report(String("wrapped_valid"),String("@wrapped_valid"),wrapped)
    let names=builtin_names()
    for n in 0..names.len(){
        if names[n]!="mob_effect"{continue}
        var list=List<Tag>()
        for name in builtin_entries(n){list.push(make_entry(name,Tag.Int(160)))}
        let tag=Tag.List(list)
        report(String("all_stock_effects"),tag.to_snbt(),tag)
    }
}
CALX
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/stew_fixture.calx -o fixture
./fixture
