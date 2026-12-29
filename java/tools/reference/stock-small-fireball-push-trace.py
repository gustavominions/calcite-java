"""Pinned #1785 CAL-3046 actual small fireball Entities.lid_push/piston_push/tick native trace.
Usage: python stock_small_fireball_push_trace.py UPSTREAM CALX (stdout TSV).
The original full native CAL-3046 regression is also executed before the added rows.
"""
import pathlib, subprocess, sys
up=pathlib.Path(sys.argv[1]).resolve()
src=(up/'src/test/cal_3046.calx').read_text()
assert 'println("ok")' in src
src=src.replace('module test.cal_3046','module test.stock_small_fireball_push_trace').replace('    println("ok")','    stock_small_fireball_push(w)')
src += r'''
fn small_fireball_level(y: f64, fall: f64, ground: bool, mixed:bool=false) -> Entities {
    var es = Entities.new()
    es.level_random = some(TapedRandom.new(3046))
    var data=JavaHashMap<String,Tag>()
    data.insert(String("Pos"),Tag.List([Tag.Double(if mixed {8.6} else {0.6}),Tag.Double(y),Tag.Double(if mixed {8.5} else {0.5})]))
    data.insert(String("Motion"),Tag.List([Tag.Double(0.0),Tag.Double(0.0),Tag.Double(0.0)]))
    data.insert(String("Rotation"),Tag.List([Tag.Float(0.0f32),Tag.Float(0.0f32)]))
    data.insert(String("fall_distance"),Tag.Double(fall))
    data.insert(String("HasBeenShot"),Tag.Byte(1i8))
    data.insert(String("LeftOwner"),Tag.Byte(1i8))
    data.insert(String("OnGround"),Tag.Byte(if ground {1i8} else {0i8}))
    data.insert(String("Fire"),Tag.Short(20i16))
    data.insert(String("acceleration_power"),Tag.Double(0.1))
    var lines=List<server.log.Entry>()
    let p=Fireball.loaded(SMALL_FIREBALL,1,7,data,mut lines) ?? panic("saved small_fireball")
    if mixed {
        var item=ItemEntity.moving(2,7,7.95,y,8.2,stone_item(),0.0,0.0,0.0)
        item.body.fall=2.0
        es.add(item)
    }
    es.add_fireball(p)
    if mixed {
        var item=ItemEntity.moving(3,7,7.95,y,8.8,stone_item(),0.0,0.0,0.0)
        item.body.fall=2.0
        es.add(item)
    }
    return es
}
fn small_fireball_landings(es: mut Entities) -> List<f64> {
    var positions=List<f64>()
    for shown in es.take_shown() {
        if let Shown.GameEvent((event, at, _, by, _)) = shown {
            if event=="minecraft:hit_ground" {
                check(by.id==1, "wrong small_fireball event source")
                positions.push(at.1)
            }
        }
    }
    return positions
}
fn stock_small_fireball_push(w: World) {
    for farmland in [false,true] {for by_lid in [false,true] {for cold in [false,true] {
        let initial = if farmland {65.96-66.0} else {66.02-66.0}
        let on=Ground {ground:state(w.f,if farmland {"farmland"} else {"stone"})}
        var es=small_fireball_level(initial,4.0,false)
        let before=drawn(es)
        if by_lid {lid(mut es,w,on)} else {piston(mut es,w,on)}
        let body=es.body_at(1) ?? panic("missing pushed body")
        let after_push=small_fireball_landings(mut es)
        let immediate=after_push.len()
        check(immediate<=1,"extra landing in push")
        let drawn_push=drawn(es)
        if cold {
            let rng=es.level_random.copy()
            es=small_fireball_level(body.y,body.fall,body.on_ground)
            es.level_random=rng
        }
        ticked(mut es,w,on)
        let after_tick=small_fireball_landings(mut es)
        let own_turn=after_tick.len()
        check(own_turn==if by_lid {1} else {0},"wrong native extra landing")
        let after=es.body_at(1) ?? panic("small fireball must remain")
        println("{farmland} {by_lid} {cold} {(initial+66.0).to_bits()} {(body.y+66.0).to_bits()} {body.vx.to_bits()} {body.vy.to_bits()} {body.vz.to_bits()} {body.fall.to_bits()} {body.on_ground} {immediate} {own_turn} {before} {drawn_push} {drawn(es)} {(after.y+66.0).to_bits()} {after.vx.to_bits()} {after.vy.to_bits()} {after.vz.to_bits()} {after.fall.to_bits()} {after.on_ground} {after.fire}")
    }}}
    let initial=65.96-66.0
    let on=Ground{ground:state(w.f,"farmland")}
    var mixed=small_fireball_level(initial,4.0,false,true)
    var here=on
    var sounds=List<EntitySound>()
    let boxes=[Aabb{min_x:0.0,min_y:0.5,min_z:0.0,max_x:1.0,max_y:1.5,max_z:1.0}]
    let p=PistonPush{x:8,y:0,z:8,state:state(w.f,"stone"),moved:state(w.f,"stone"),facing:DOWN,movement:DOWN,current:0.0,delta:0.5,bounce:false,fix_base:false,sticky:false}
    mixed.piston_push(w.lf,w.f,w.m,w.t,Plain{},mut here,List<Follower>(),p,boxes.to_list(),1.0,100i64,false,mut sounds,none)
    print("mixed")
    for shown in mixed.take_shown(){
        if let Shown.GameEvent((event,_,_,by,_))=shown{
            if event=="minecraft:hit_ground"{print(" {by.id}")}
        }
    }
    println(" {drawn(mixed)}")
}
'''
src=src.replace("import world.fireball.{Fireball, LARGE_FIREBALL}","import world.fireball.{Fireball, LARGE_FIREBALL, SMALL_FIREBALL}")
src=src.replace('import world.tnt.{PrimedTnt}','import world.tnt.{PrimedTnt}\nimport server.log.{Entry}').replace('List<server.log.Entry>()','List<Entry>()')
subprocess.run([sys.argv[2],'run','--stdin','src/test/stock_small_fireball_push_trace.calx'],cwd=up,input=src.encode(),check=True)
