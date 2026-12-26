#!/usr/bin/env bash
# usage: bash reproduce-stock-berry-wool-rays.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module berry_wool_rays_fixture'
extract src/world/vibrations.calx '/^pub fn line_blocks(/,/^}$/p; /^pub fn occlusion_lines(/,/^}$/p; /^fn sign(/,/^}$/p; /^fn frac(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    for (x,y,z) in [(0,0,0),(15,6,15),(-17,-5,-17),(30000000,0,-30000000)]{
        for dx in -2..3{for dy in -2..3{for dz in -2..3{
            if dx==0 and dy==0 and dz==0{continue}
            let origin=(f64(x)+0.5,f64(y)+0.5,f64(z)+0.5)
            let dest=(f64(x+dx)+0.5,f64(y+dy)+0.5,f64(z+dz)+0.5)
            let lines=occlusion_lines(origin,dest)
            for way in 0..lines.len(){
                let (from,to)=lines[way];let cells=line_blocks(from,to)
                var wire=List<String>();for (bx,by,bz) in cells{wire.push("{bx},{by},{bz}")}
                let ordered=wire.join(";")
                println("{x}|{y}|{z}|{dx}|{dy}|{dz}|{way}|{ordered}")
            }
        }}}
    }
    // Same physical fixture geometry: far wool, one corner and center wool.
    for (wx,wy,wz) in [(2,6,8),(5,6,4),(6,6,6)]{
        let lines=occlusion_lines((4.5,6.5,4.5),(8.5,6.5,8.5));var hits=0
        for (from,to) in lines{
            let cells=line_blocks(from,to)
            for (x,y,z) in cells{if x==wx and y==wy and z==wz{hits+=1;break}}
        }
        if (wx==2 and hits!=0) or (wx==5 and (hits<=0 or hits>=6)) or (wx==6 and hits!=6){panic("native physical wool fixture geometry")}
    }
}
CALX
} > "$work/src/berry_wool_rays_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/berry_wool_rays_fixture.calx -o fixture
./fixture
