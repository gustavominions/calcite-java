package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Source-based scalar native travel_in_air receipts, through the actual stock resident owner and Anvil. */
public final class ResidentPlainVerticalTravelTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final int WEB=id("cobweb"),BERRY=id("sweet_berry_bush");
    private static final double DRAG=(double)(1F-(1F-.98F)*1F);
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static void same(double actual,double wanted){
        check(Double.doubleToRawLongBits(actual)==Double.doubleToRawLongBits(wanted),actual+" != "+wanted);
    }
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag body(String name,double x,double y,double vy,double fall,boolean noAi){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+name));f.put("UUID",LiveItemEntities.uuidTag(new UUID(0,47)));
        f.put("Pos",vector(x,y,8.5));f.put("Motion",vector(0,vy,0));f.put("fall_distance",new DoubleTag(fall));
        if(noAi)f.put("NoAI",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil store)throws Exception{
        level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
        return ResidentWaterFallTest.residents(level,store,true);
    }
    private static CompoundTag row(ItemEntityAnvil store)throws Exception{
        return store.read(COL).entities().stream().filter(r->r.children().get("id") instanceof StringTag t&&!t.value().equals("minecraft:oak_boat")).findFirst().orElseThrow();
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,double x,double y,double vy,double fall)throws Exception{
        var mob=owner.mobViews().getFirst();
        same(mob.position().x(),x);same(mob.position().y(),y);same(mob.position().z(),8.5);
        same(mob.velocity().x(),0);same(mob.velocity().z(),0);same(mob.velocity().y(),vy);
        check(!mob.ground(),"witness must remain airborne");
        var saved=row(disk).children();var motion=(ListTag)saved.get("Motion");var pos=(ListTag)saved.get("Pos");
        same(((DoubleTag)motion.elements().get(1)).value(),vy);
        same(((DoubleTag)pos.elements().get(1)).value(),y);
        same(((DoubleTag)saved.get("fall_distance")).value(),fall);
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static double clamp(double v){return Math.abs(v)<.003?0:v+0.0;}
    private static void dry(String species,double initial,boolean restart)throws Exception{
        dry(species,initial,restart,false);
    }
    private static void dry(String species,double initial,boolean restart,boolean noGravity)throws Exception{
        Path root=Files.createTempDirectory("resident-native-vertical");
        try{
            var disk=new ItemEntityAnvil(root);
            double y=75,vy=initial,fall=7.5;
            var f=new LinkedHashMap<>(body(species,8.5,y,vy,fall,false).children());
            if(noGravity)f.put("NoGravity",new ByteTag((byte)1));
            disk.initializeIfAbsent(COL,List.of(new CompoundTag(f)),0,()->{});
            for(int part=0;part<(restart?2:1);part++){
                if(part!=0)disk=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
                    var owner=open(level,disk);
                    int first=part==0?1:4,last=restart?(part==0?3:6):6;
                    for(int tick=first;tick<=last;tick++){
                        // Living.ai_start_as snaps first; travel moves before
                        // its default gravity and f32-promoted air drag.
                        double old=y;
                        double wanted=clamp(vy);y=y+wanted;vy=(wanted-(noGravity?0:.08))*DRAG;
                        if(y-old<0)fall=fall-(y-old);
                        owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                        verify(owner,disk,8.5,y,vy,fall);
                        if(noGravity)check(row(disk).children().get("NoGravity") instanceof ByteTag g&&g.value()==1,"saved NoGravity");
                    }
                }
            }
        }finally{clean(root);}
    }
    private static void noGravityRefused(boolean noAi)throws Exception{
        Path root=Files.createTempDirectory("resident-no-gravity-refused");
        try{
            var store=new ItemEntityAnvil(root);
            var f=new LinkedHashMap<>(body("cow",8.5,75,.4,3,noAi).children());
            f.put("NoGravity",new ByteTag((byte)1));
            if(!noAi)f.put("attributes",new ListTag(10,List.of()));
            store.initializeIfAbsent(COL,List.of(new CompoundTag(f)),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                var owner=open(level,store);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                // NoAI skips travel; explicit attributes are outside this proof
                // and retain the previous fallback, not a certified native result.
                verify(owner,store,8.5,noAi?75:75+.4,noAi?.4:.4*.98,3);
            }
        }finally{clean(root);}
    }
    private static void sticky(int block,double factor,boolean exit,boolean restart)throws Exception{
        Path root=Files.createTempDirectory("resident-native-vertical-stuck");
        try{
            var disk=new ItemEntityAnvil(root);double y=65.1,vy=-.4,fall;
            disk.initializeIfAbsent(COL,List.of(body("cow",8.5,y,vy,7.5,false)),0,()->{});
            try(var level=ResidentWaterFallTest.level(block);var hold=level.holdSpawn(COL)){
                var owner=open(level,disk);
                double next=y+vy;fall=y-next;y=next;vy=(vy-.08)*DRAG;
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});verify(owner,disk,8.5,y,vy,fall);
                if(!restart){
                    if(exit)level.editable(COL).orElseThrow().world().setBlock(8,64,8,0);
                    // Previous contact consumes exactly once, including after
                    // its block was removed; postmove gravity sees zero carry.
                    next=y+clamp(vy)*factor;
                    fall=(exit?fall:0)+(y-next);y=next;vy=-.08*DRAG;
                    owner.tick(List.of(COL),2,2);owner.flush(2,()->{});verify(owner,disk,8.5,y,vy,fall);
                    // If the block was removed the third move is not scaled.
                    next=y+clamp(vy)*(exit?1:factor);
                    fall=(exit?fall:0)+(y-next);y=next;vy=(exit?vy-.08:-.08)*DRAG;
                    owner.tick(List.of(COL),3,2);owner.flush(3,()->{});verify(owner,disk,8.5,y,vy,fall);
                }
            }
            if(restart){
                disk=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(block);var hold=level.holdSpawn(COL)){
                    var owner=open(level,disk);double wanted=clamp(vy),next=y+wanted;
                    // Body.stuck is transient, so saved Motion comes before
                    // gravity unscaled in the first reopened move.
                    fall=y-next;y=next;vy=(wanted-.08)*DRAG;
                    owner.tick(List.of(COL),2,2);owner.flush(2,()->{});verify(owner,disk,8.5,y,vy,fall);
                }
            }
        }finally{clean(root);}
    }
    private static void stationary(int block,boolean contact)throws Exception{
        Path root=Files.createTempDirectory("resident-native-noai-contact");
        try{
            var disk=new ItemEntityAnvil(root);
            disk.initializeIfAbsent(COL,List.of(body("cow",8.5,64.25,.125,7.5,true)),0,()->{});
            try(var level=ResidentWaterFallTest.level(block);var hold=level.holdSpawn(COL)){
                var owner=open(level,disk);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                verify(owner,disk,8.5,64.25,.125,contact?0:7.5);
            }
        }finally{clean(root);}
    }
    private static void refused(String kind)throws Exception{
        Path root=Files.createTempDirectory("resident-native-vertical-refused");
        try{
            var disk=new ItemEntityAnvil(root);
            double x=kind.equals("edge")?1:8.5;
            var cow=body("cow",x,75,0,0,false);
            if(kind.equals("attributes")){
                var f=new LinkedHashMap<>(cow.children());f.put("attributes",new ListTag(10,List.of()));cow=new CompoundTag(f);
            }
            var rows=new ArrayList<CompoundTag>();rows.add(cow);
            if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                    "UUID",LiveItemEntities.uuidTag(new UUID(2,48)),"Pos",vector(8,80,8),"Motion",vector(0,0,0))));
            disk.initializeIfAbsent(COL,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
                var owner=open(level,disk);
                if(kind.equals("solid-shell"))level.editable(COL).orElseThrow().world().setBlock(8,72,8,id("stone"));
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                // Legacy movement still applies: no unsupported native
                // witness is promoted merely because the endpoint is free.
                same(owner.mobViews().getFirst().position().y(),75-.08);
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        noGravityRefused(true);noGravityRefused(false);
        dry("pig",.4,true,true);
        dry("cow",-.003,false,true);
        dry("sheep",.0029,false,true);
        dry("mooshroom",-.4,false,true);
        for(double v:new double[]{0,.0029,-.0029,.003,-.003,.4,-.4})dry("cow",v,false);
        dry("pig",-.4,true);dry("sheep",0,false);dry("mooshroom",.003,false);
        sticky(WEB,(double).05F,false,false);
        sticky(BERRY,.75,false,false);
        sticky(WEB,(double).05F,true,false);
        sticky(WEB,(double).05F,false,true);
        stationary(WEB,true);stationary(BERRY,true);stationary(0,false);
        for(String kind:List.of("attributes","opaque","edge","solid-shell"))refused(kind);
        System.out.println("ResidentPlainVerticalTravelTest: 27 physical Anvil scenarios, exact snap/position/post-gravity float order, pending sticky/exit/reopen, NoAI stationary contacts, four refused witnesses");
    }
}
