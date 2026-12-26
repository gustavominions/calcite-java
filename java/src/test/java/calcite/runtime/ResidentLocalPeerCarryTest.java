package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Local, conservative peer exclusion through actual resident movement and physical owner rows. */
public final class ResidentLocalPeerCarryTest {
    private static final ChunkPos C=new ChunkPos(0,0),E=new ChunkPos(1,0);
    private static final UUID MOVER=new UUID(0,47),PEER=new UUID(0,48),PLAYER=new UUID(0,49);
    private static final Vec3 ZERO=new Vec3(0,0,0),START=new Vec3(8.5,75,8.5),VELOCITY=new Vec3(.4,.125,-.2);
    private static final double AIR=(double)(1F-(1F-.91F)*1F),UP=(double)(1F-(1F-.98F)*1F);
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void same(double got,double want){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(want),got+" != "+want);}
    private static void same(Vec3 got,Vec3 want){same(got.x(),want.x());same(got.y(),want.y());same(got.z(),want.z());}
    private static ListTag vector(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static Vec3 vector(Tag tag){
        var t=((ListTag)tag).elements();
        return new Vec3(((DoubleTag)t.get(0)).value(),((DoubleTag)t.get(1)).value(),((DoubleTag)t.get(2)).value());
    }
    private static Vec3 plus(Vec3 p,Vec3 v){return new Vec3(p.x()+v.x(),p.y()+v.y(),p.z()+v.z());}
    private static Vec3 fullCarry(Vec3 v){return new Vec3(v.x()*AIR,v.y()*UP,v.z()*AIR);}
    private static Vec3 legacyAsk(Vec3 v){return new Vec3(v.x()*.5,v.y(),v.z()*.5);}
    private static Vec3 legacyCarry(Vec3 a){return new Vec3(a.x()*.91,a.y()*.98,a.z()*.91);}
    private static CompoundTag body(String type,UUID uuid,Vec3 p,Vec3 v,boolean noAi,boolean attributes){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vector(p));f.put("Motion",vector(v));f.put("fall_distance",new DoubleTag(0));f.put("NoGravity",new ByteTag((byte)1));
        if(noAi)f.put("NoAI",new ByteTag((byte)1));
        if(attributes)f.put("attributes",new ListTag(10,List.of()));
        return new CompoundTag(f);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil store,UUID uuid,ChunkPos col,Vec3 p,Vec3 v)throws Exception{
        var mob=owner.mobViews().stream().filter(m->m.uuid().equals(uuid)).findFirst().orElseThrow();
        same(mob.position(),p);same(mob.velocity(),v);
        var saved=store.read(col).entities().stream().filter(r->LiveItemEntities.uuidTag(uuid).equals(r.children().get("UUID")))
                .findFirst().orElseThrow().children();
        same(vector(saved.get("Pos")),p);same(vector(saved.get("Motion")),v);
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void load(TicketedStockLevel level,ChunkPos... cols)throws Exception{
        level.settleBetweenTicks();for(var c:cols){level.startWork(c,true);level.startWork(c,false);}
    }
    private static void track(LiveItemEntities owner,Vec3 p){
        var physics=new AuthoritativeMovement.Physics(p,ZERO,true,false,false,false,null,false);
        var snapshot=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,900,snapshot);
    }
    private static void local(boolean player,boolean close)throws Exception{
        Path root=Files.createTempDirectory("resident-local-carry");
        try{
            var disk=new ItemEntityAnvil(root);var other=new Vec3(close?7:3,75,close?7:3);
            var rows=new ArrayList<CompoundTag>();
            rows.add(body("cow",MOVER,START,VELOCITY,false,false));
            if(!player)rows.add(body("pig",PEER,other,ZERO,true,false));
            disk.initializeIfAbsent(C,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
                load(level,C);var owner=ResidentWaterFallTest.residents(level,disk,true);
                Vec3 p=START,v=VELOCITY;
                for(int tick=1;tick<=(close?1:4);tick++){
                    if(player)track(owner,other);
                    owner.tick(List.of(C),tick,2);owner.flush(tick,()->{});
                    var ask=close?legacyAsk(v):v;p=plus(p,ask);v=close?legacyCarry(ask):fullCarry(v);
                    verify(owner,disk,MOVER,C,p,v);
                    if(!player)verify(owner,disk,PEER,C,other,ZERO);
                }
            }
        }finally{clean(root);}
    }
    private static void uncertainAdmissionLifecycle()throws Exception{
        Path root=Files.createTempDirectory("resident-carry-uncertain");
        try{
            var disk=new ItemEntityAnvil(root);var other=new Vec3(24,75,8.5);
            disk.initializeIfAbsent(C,List.of(body("cow",MOVER,START,VELOCITY,false,false)),0,()->{});
            disk.initializeIfAbsent(E,List.of(body("pig",PEER,other,ZERO,true,true)),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var c=level.holdSpawn(C);var e=level.holdSpawn(E)){
                load(level,C,E);var owner=ResidentWaterFallTest.residents(level,disk,true);owner.activate(E);
                Vec3 p=START,v=VELOCITY;
                // The uncertain native peer's bounds are not certified even
                // at a distance, and its owner withdrawal changes that proof.
                for(int tick=1;tick<=3;tick++){
                    if(tick==2)owner.unload(E);
                    if(tick==3)owner.activate(E);
                    owner.tick(List.of(C),tick,2);owner.flush(tick,()->{});
                    var ask=tick==2?v:legacyAsk(v);p=plus(p,ask);v=tick==2?fullCarry(v):legacyCarry(ask);
                    verify(owner,disk,MOVER,C,p,v);
                }
            }
        }finally{clean(root);}
    }
    private static void relocatedPeer()throws Exception{
        Path root=Files.createTempDirectory("resident-carry-relocated-peer");
        try{
            var disk=new ItemEntityAnvil(root);
            Vec3 other=new Vec3(15.8,75,8.5),target=new Vec3(23.2,75,8.5),rush=new Vec3(10,0,0);
            disk.initializeIfAbsent(C,List.of(body("pig",PEER,other,rush,false,false)),0,()->{});
            disk.initializeIfAbsent(E,List.of(body("cow",MOVER,target,VELOCITY,false,false)),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var c=level.holdSpawn(C);var e=level.holdSpawn(E)){
                load(level,C,E);var owner=ResidentWaterFallTest.residents(level,disk,true);owner.activate(E);
                // This approach cannot certify isolation and crosses by its
                // previous fallback. The receiving section must nonetheless
                // acquire the index entry before a future admission query.
                owner.tick(List.of(C),1,2);owner.flush(1,()->{});
                var ask=legacyAsk(rush);verify(owner,disk,PEER,E,plus(other,ask),legacyCarry(ask));
                check(disk.read(C).entities().isEmpty(),"old peer owner still persisted");
                owner.tick(List.of(E),2,2);owner.flush(2,()->{});
                ask=legacyAsk(VELOCITY);verify(owner,disk,MOVER,E,plus(target,ask),legacyCarry(ask));
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        local(false,false);local(true,false);local(false,true);local(true,true);
        uncertainAdmissionLifecycle();relocatedPeer();
        System.out.println("ResidentLocalPeerCarryTest: six physical scenarios, distant/near resident and player, uncertain unload/re-admission, cross-owner index relocation");
    }
}
