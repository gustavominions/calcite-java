"""Pinned #1785 CAL-3046 actual Entities.lid_push/piston_push/tick native trace.
Usage: python stock_snowball_push_trace.py UPSTREAM CALX (stdout TSV).
The original full native CAL-3046 regression is also executed before the added rows.
"""
import pathlib, subprocess, sys
up=pathlib.Path(sys.argv[1]).resolve()
src=(up/'src/test/cal_3046.calx').read_text()
assert 'println("ok")' in src
src=src.replace('module test.cal_3046','module test.stock_snowball_push_trace').replace('    println("ok")','    stock_snowball_push(w)')
src += r'''
fn snowball_level(y: f64, fall: f64, ground: bool) -> Entities {
    var es = Entities.new()
    es.level_random = some(TapedRandom.new(3046))
    var item=JavaHashMap<String,Tag>()
    item.insert(String("id"),Tag.Str(String("minecraft:snowball")))
    item.insert(String("count"),Tag.Int(1))
    var data=JavaHashMap<String,Tag>()
    data.insert(String("Pos"),Tag.List([Tag.Double(0.6),Tag.Double(y),Tag.Double(0.5)]))
    data.insert(String("Motion"),Tag.List([Tag.Double(0.0),Tag.Double(0.0),Tag.Double(0.0)]))
    data.insert(String("Rotation"),Tag.List([Tag.Float(0.0f32),Tag.Float(0.0f32)]))
    data.insert(String("fall_distance"),Tag.Double(fall))
    data.insert(String("HasBeenShot"),Tag.Byte(1i8))
    data.insert(String("LeftOwner"),Tag.Byte(1i8))
    data.insert(String("OnGround"),Tag.Byte(if ground {1i8} else {0i8}))
    var lines=List<server.log.Entry>()
    let p=ThrownItem.loaded_snowball(1,7,data,some(Tag.Compound(item)),mut lines) ?? panic("saved snowball")
    es.add_thrown(p)
    return es
}
fn snowball_landings(es: mut Entities) -> List<f64> {
    var positions=List<f64>()
    for shown in es.take_shown() {
        if let Shown.GameEvent((event, at, _, by, _)) = shown {
            if event=="minecraft:hit_ground" {
                check(by.id==1, "wrong snowball event source")
                positions.push(at.1)
            }
        }
    }
    return positions
}
fn stock_snowball_push(w: World) {
    for farmland in [false,true] {for by_lid in [false,true] {for cold in [false,true] {
        let initial = if farmland {65.96-66.0} else {66.02-66.0}
        let on=Ground {ground:state(w.f,if farmland {"farmland"} else {"stone"})}
        var es=snowball_level(initial,4.0,false)
        let before=drawn(es)
        if by_lid {lid(mut es,w,on)} else {piston(mut es,w,on)}
        let body=es.body_at(1) ?? panic("missing pushed body")
        let after_push=snowball_landings(mut es)
        let immediate=after_push.len()
        check(immediate<=1,"extra landing in push")
        let drawn_push=drawn(es)
        if cold {
            let rng=es.level_random.copy()
            es=snowball_level(body.y,body.fall,body.on_ground)
            es.level_random=rng
        }
        ticked(mut es,w,on)
        let after_tick=snowball_landings(mut es)
        let own_turn=after_tick.len()
        check(own_turn==1,"missing native own landing")
        println("{farmland} {by_lid} {cold} {(initial+66.0).to_bits()} {(body.y+66.0).to_bits()} {body.vx.to_bits()} {body.vy.to_bits()} {body.vz.to_bits()} {body.fall.to_bits()} {body.on_ground} {immediate} {own_turn} {before} {drawn_push} {drawn(es)} {es.body_at(1)==none} {(after_tick[0]+66.0).to_bits()}")
    }}}
}
'''
src=src.replace('import world.tnt.{PrimedTnt}','import world.tnt.{PrimedTnt}\nimport server.log.{Entry}').replace('List<server.log.Entry>()','List<Entry>()')
subprocess.run([sys.argv[2],'run','--stdin','src/test/stock_snowball_push_trace.calx'],cwd=up,input=src.encode(),check=True)
