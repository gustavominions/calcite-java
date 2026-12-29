"""#1785 CAL-3053 actual native Fireball.go/tick_end with the CAL-3046 held ground fixture.
Usage: python stock-small-fireball-rain-trace.py UPSTREAM CALX
Original native CAL-3046 checks run first. Ground owns the native actual rain/roof on the source body; the parallel one-key ChunkReads suffix uses the native cache; Java supplies physical terrain/biomes.
"""
import pathlib,subprocess,sys
up=pathlib.Path(sys.argv[1]).resolve()
src=(up/'src/test/cal_3046.calx').read_text()
src=src.replace('module test.cal_3046','module test.stock_small_fireball_rain_trace')
src=src.replace('import world.fireball.{Fireball, LARGE_FIREBALL}', 'import world.fireball.{Fireball, LARGE_FIREBALL, SMALL_FIREBALL}\nimport server.log.{Entry}\nimport random.xoroshiro.{mix_stafford13}\nimport world.entity_data.{SHARED_FLAGS}\nimport world.chunk_reads.{ChunkReads, READ_FULL, READ_BIOMES}')
src=src.replace('    ground: u32\n}', '    ground: u32\n    rain_mode:i32=0\n}')
src=src.replace('        return some(if y < 0 { self.ground } else { 0u32 })', '''        return some(if y < 0 or (self.rain_mode==3 and y==20) { self.ground } else { 0u32 })''')
src=src.replace('    fn rains_on(self, x: i32, y: i32, z: i32) -> bool {\n        _ = x + y + z\n        return false\n    }', '''    fn rains_at_all(self)->bool{return self.rain_mode!=0}
    fn rains_on(self, x: i32, y: i32, z: i32) -> bool {
        _=x+y+z
        if self.rain_mode==3{return false}
        return self.rain_mode==1
    }''')
src=src.replace('    println("ok")','    small_fireball_rain(w)')
src+=r'''
fn small_fireball_rain(w: World) {
    let f=w.f.copy()
    let t=w.t.copy()
    let m=w.m.copy()
    for mode in 0..4 {
        let cache=ChunkReads.new()
        let level=Ground {ground:state(w.f,"stone"),rain_mode:mode}
        for moving in [false,true] {for cold in [false,true] {
            var tags=JavaHashMap<String,Tag>()
            tags.insert(String("id"),Tag.Str(String("minecraft:small_fireball")))
            tags.insert(String("Pos"),Tag.List([Tag.Double(8.5),Tag.Double(10.0),Tag.Double(8.5)]))
            tags.insert(String("Motion"),Tag.List([Tag.Double(if moving {0.05} else {0.0}),Tag.Double(0.0),Tag.Double(0.0)]))
            tags.insert(String("Rotation"),Tag.List([Tag.Float(0.0f32),Tag.Float(0.0f32)]))
            tags.insert(String("HasBeenShot"),Tag.Byte(1i8))
            tags.insert(String("LeftOwner"),Tag.Byte(1i8))
            tags.insert(String("Fire"),Tag.Short(20i16))
            tags.insert(String("acceleration_power"),Tag.Double(0.1))
            var lines=List<Entry>()
            let seed=mix_stafford13(3053i64^1i64)
            var b=Fireball.loaded(SMALL_FIREBALL,1,seed,tags,mut lines) ?? panic("small fireball")
            for n in 1..=4 {
                if cold and n==3 {
                    let Tag.Compound(saved)=b.saved() else panic("cold row")
                    b=Fireball.loaded(SMALL_FIREBALL,1,seed,saved,mut lines) ?? panic("cold fireball")
                }
                cache.clear()
                var sounds=List<EntitySound>()
                b.tick_begin()
                b.tick_start(f,m,level,(-29999984.0,-29999984.0,29999984.0,29999984.0))
                check(b.way.missed,"ray must be open")
                b.go(f,t,level,none,mut sounds)
                let between=b.body.fire
                b.tick_end(f,t,level,-64,false,none,mut sounds)
                print("{mode} {moving} {cold} {n} {b.body.x.to_bits()} {(b.body.y-60.0).to_bits()} {b.body.vx.to_bits()} {between} {b.body.fire} {b.data.byte(SHARED_FLAGS)} {b.body.random.raw_seed()} {sounds.len()} ")
                // All actual source clip, inside and fluid reads here
                // share this one held key. Ordinary rain then inserts a
                // distinct BIOMES key; FULL hits do not reorder it.
                _=cache.get(0,READ_FULL,true,true)
                if mode==1 or mode==2{_=cache.get(0,READ_BIOMES,true,false)}
                _=cache.get(0,READ_FULL,true,false)
                for i in 0usize..4usize {
                    if let (k,st)=cache.slot(i){print("{k}:{st},")}
                }
                println("")
            }
        }}
    }
}
'''
# Output just machine rows.
out=subprocess.run([sys.argv[2],'run','--stdin','src/test/stock_small_fireball_rain_trace.calx'],cwd=up,input=src.encode(),stdout=subprocess.PIPE,check=True)
for line in out.stdout.decode().splitlines():
    if line and line[0].isdigit(): print(line)
