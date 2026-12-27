package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** CAL-3051: a retained dead body skips living inside effects, not its exact residual motion. */
public final class ResidentCorpseDryContactTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,84);
    private static final String[] SPECIES={"cow","pig","sheep","mooshroom","zombie","chicken","blaze"};
    private static final float[] WIDTH={.9F,.9F,.9F,.9F,.6F,.4F,.6F};
    private static final float[] HEIGHT={1.4F,.9F,1.3F,1.4F,1.95F,.7F,1.8F};
    private static final double ACROSS=(double)(1F*(1F-(1F-.91F)*1F)),UP=(double)(1F-(1F-.98F)*1F);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private record Wall(int x,int z,boolean roof,Vec3 position,Vec3 velocity,int ticks){}
    private static final List<Wall> WALLS=List.of(
            new Wall(1,0,false,new Vec3(8.3,72.2,8.5),new Vec3(.52,-.0625,.2),4),
            new Wall(-1,0,false,new Vec3(8.7,72.2,8.5),new Vec3(-.52,.08,-.2),4),
            new Wall(0,1,false,new Vec3(8.5,72.2,8.3),new Vec3(.2,-.125,.52),4),
            new Wall(0,-1,false,new Vec3(8.5,72.2,8.7),new Vec3(-.2,.08,-.52),4),
            new Wall(1,-1,false,new Vec3(8.3,72.2,8.7),new Vec3(.52,-.06,-.52),4),
            new Wall(0,0,true,new Vec3(8.5,72.03,8.5),new Vec3(.12,1.4,.16),2));
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static void raw(double a,double b,String why){eq(Double.doubleToRawLongBits(a),Double.doubleToRawLongBits(b),why);}
    private static void raw(Vec3 a,Vec3 b,String why){raw(a.x(),b.x(),why+" X");raw(a.y(),b.y(),why+" Y");raw(a.z(),b.z(),why+" Z");}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int sticky(int age){return age<0?state("cobweb"):
            REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sweet_berry_bush"),
                    "properties",new CompoundTag(Map.of("age",new StringTag(Integer.toString(age)))))));}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(int species,Vec3 p,Vec3 v,boolean noAi,boolean noGravity,int death){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+SPECIES[species]));fields.put("UUID",LiveItemEntities.uuidTag(ID));
        fields.put("Pos",vec(p));fields.put("Motion",vec(v));fields.put("fall_distance",new DoubleTag(4.25));
        fields.put("Health",new FloatTag(0));fields.put("DeathTime",new ShortTag((short)death));
        if(noAi)fields.put("NoAI",new ByteTag((byte)1));if(noGravity)fields.put("NoGravity",new ByteTag((byte)1));
        if(species==5)fields.put("EggLayTime",new IntTag(5000));return new CompoundTag(fields);
    }
    private static double snap(double v){return (Math.abs(v)<.003?0.0:v)+0.0;}
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain change");});
        var fluid=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluid));
        var o=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        o.bindBodySeeds(new RegionCounters.Seeds(3051L,0),()->1234L);o.activate(COL);return o;
    }
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,Vec3 feet,Vec3 v,double fall,int death,String label,boolean cold)throws Exception{
        var m=o.mobViews().stream().filter(n->ID.equals(n.uuid())).findFirst().orElseThrow();
        var liveV=cold?new Vec3(v.x()==0?0:v.x(),v.y()==0?0:v.y(),v.z()==0?0:v.z()):v;
        raw(m.position(),feet,label+" position");raw(m.velocity(),liveV,label+" carry");
        eq(m.ground(),false,label+" airborne");eq(m.health(),0f,label+" corpse");
        var t=disk.read(COL).entities().stream().filter(n->ID.equals(LiveItemEntities.uuid(n.children().get("UUID")))).findFirst().orElseThrow().children();
        eq(t.get("Pos"),vec(feet),label+" Anvil position");eq(t.get("Motion"),vec(v),label+" Anvil velocity");
        raw(((DoubleTag)t.get("fall_distance")).value(),fall,label+" Anvil fall");
        eq(((ShortTag)t.get("DeathTime")).value(),(short)death,label+" death time");
        eq(t.containsKey("stuck"),false,label+" no living stick");eq(o.views().size(),0,label+" no item effects");
        if(t.get("EggLayTime") instanceof IntTag egg)eq(egg.value(),5000,label+" no dead egg timer");
    }
    private static void patch(TicketedStockLevel level,int id)throws Exception{
        var world=level.editable(COL).orElseThrow().world();
        for(int z=7;z<=9;z++)for(int y=69;y<=76;y++)for(int x=7;x<=9;x++)world.setBlock(x,y,z,id);
    }
    private static void stickyScene(TicketedStockLevel level,Path root,int sp,int age,boolean noAi,boolean noGravity)throws Exception{
        var p=new Vec3(8.3,72.2,8.5);
        Vec3 v=noAi?new Vec3(.0029,age%2==0?-.0049:-.125,-.003):new Vec3(.18,-.125,-.18);
        double fall=4.25;int death=0,ticks=noAi?4:5;
        String label=SPECIES[sp]+"/sticky"+age+"/"+noAi+"/"+noGravity;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(row(sp,p,v,noAi,noGravity,0)),0,()->{});
        patch(level,sticky(age));
        try{
            var owner=open(level,disk);var rng=owner.bodyRandomState(ID).orElseThrow();
            for(int tick=1;tick<=ticks;tick++){
                double y=sp==6&&v.y()<0?v.y()*.6:v.y();
                var ask=new Vec3(snap(v.x()),snap(y),snap(v.z()));
                if(noAi){
                    v=sp==5&&ask.y()<0?new Vec3(ask.x(),ask.y()*.6,ask.z()):ask;
                }else{
                    // A dead body's inside list is empty; neither web nor
                    // berry assigns stick, hurts it, or resets prior fall.
                    var next=new Vec3(p.x()+ask.x(),p.y()+ask.y(),p.z()+ask.z());
                    if(next.y()<p.y())fall-=next.y()-p.y();p=next;
                    v=new Vec3(ask.x()*ACROSS,(ask.y()-(noGravity?0:.08))*UP,ask.z()*ACROSS);
                }
                owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                verify(owner,disk,p,v,fall,++death,label+" tick "+tick,false);
                eq(owner.bodyRandomState(ID).orElseThrow(),rng,label+" no body random draw");
                if(tick==2){owner.unload(COL);disk=new ItemEntityAnvil(root);owner=open(level,disk);rng=owner.bodyRandomState(ID).orElseThrow();
                    verify(owner,disk,p,v,fall,death,label+" reopened",true);}
            }
        }finally{patch(level,0);}
    }
    private static int face(int n){return n>0?9:7;}
    private static void walls(TicketedStockLevel level,Wall c,int state)throws Exception{
        var w=level.editable(COL).orElseThrow().world();
        if(c.x!=0)for(int y=68;y<=75;y++)for(int z=6;z<=11;z++)w.setBlock(face(c.x),y,z,state);
        if(c.z!=0)for(int y=68;y<=75;y++)for(int x=6;x<=11;x++)w.setBlock(x,y,face(c.z),state);
        if(c.roof)for(int z=6;z<=11;z++)for(int x=6;x<=11;x++)w.setBlock(x,74,z,state);
    }
    private static double clip(double h,double p,double v,int side){
        if(side>0&&v>0)return Math.min(v,9.0-(p+h));
        if(side<0&&v<0)return Math.max(v,8.0-(p-h));return v;
    }
    private static double bounced(double v,double moved){return Math.abs(v-moved)>=(double)1.0e-5F?-v*0.0:v;}
    private static void wallScene(TicketedStockLevel level,Path root,int sp,int kind,boolean noGravity)throws Exception{
        var c=WALLS.get(kind);var p=c.position;var v=c.velocity;double fall=4.25;
        String label=SPECIES[sp]+"/wall"+kind+"/"+noGravity;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(row(sp,p,v,false,noGravity,0)),0,()->{});
        walls(level,c,state((kind%2)==0?"stone":"dirt"));
        try{
            var owner=open(level,disk);var rng=owner.bodyRandomState(ID).orElseThrow();
            for(int tick=1;tick<=c.ticks;tick++){
                var a=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                double mx=clip((double)(WIDTH[sp]/2F),p.x(),a.x(),c.x),mz=clip((double)(WIDTH[sp]/2F),p.z(),a.z(),c.z);
                double my=c.roof&&a.y()>0?Math.min(a.y(),74.0-(p.y()+(double)HEIGHT[sp])):a.y();
                var next=new Vec3(p.x()+mx,p.y()+my,p.z()+mz);if(next.y()<p.y())fall-=next.y()-p.y();p=next;
                double vy=my!=a.y()?(0.0-a.y())*1.0*0.0:a.y();
                v=new Vec3(bounced(a.x(),mx)*ACROSS,(vy-(noGravity?0:.08))*UP,bounced(a.z(),mz)*ACROSS);
                owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                verify(owner,disk,p,v,fall,tick,label+" tick "+tick,false);
                eq(owner.bodyRandomState(ID).orElseThrow(),rng,label+" no body RNG draw");
                if(tick==Math.max(1,c.ticks/2)){owner.unload(COL);disk=new ItemEntityAnvil(root);owner=open(level,disk);rng=owner.bodyRandomState(ID).orElseThrow();
                    verify(owner,disk,p,v,fall,tick,label+" reopened",true);}
            }
        }finally{walls(level,c,0);}
    }
    private static void refused(TicketedStockLevel level,Path root,String kind)throws Exception{
        var p=new Vec3(8.3,72.2,8.5);var v=new Vec3(.18,-.125,-.18);
        int death=kind.equals("retire")?19:0;
        var fields=new LinkedHashMap<>(row(0,p,v,false,true,death).children());
        if(kind.equals("attributes"))fields.put("attributes",new ListTag(10,List.of()));
        var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(fields));
        if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(3051,85)),
                "Pos",vec(new Vec3(6.5,72,6.5)),"Motion",vec(new Vec3(0,0,0)))));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,rows,0,()->{});
        patch(level,sticky(3));
        var world=level.editable(COL).orElseThrow().world();
        if(kind.equals("water")||kind.equals("powder"))world.setBlock(9,74,9,state(kind.equals("water")?"water":"powder_snow"));
        try{
            var owner=open(level,disk);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            if(kind.equals("retire")){
                eq(owner.mobViews().isEmpty(),true,"native terminal turn removal");
                eq(disk.read(COL).entities().isEmpty(),true,"physical terminal removal");
            }else verify(owner,disk,p,v,4.25,1,kind+" refused",false);
        }finally{patch(level,0);}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("resident-corpse-dry-contact");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(args.length>0){stickyScene(level,root.resolve("probe"),0,-1,false,false);return;}
            for(int sp=0;sp<7;sp++)for(int age=-1;age<=3;age++)for(boolean noGravity:List.of(false,true)){
                stickyScene(level,root.resolve("still-"+sp+"-"+age+"-"+noGravity),sp,age,true,noGravity);
                if(sp<5)stickyScene(level,root.resolve("active-"+sp+"-"+age+"-"+noGravity),sp,age,false,noGravity);
            }
            for(int sp=0;sp<5;sp++)for(int k=0;k<WALLS.size();k++)for(boolean g:List.of(false,true))
                wallScene(level,root.resolve("wall-"+sp+"-"+k+"-"+g),sp,k,g);
            for(String control:List.of("water","powder","attributes","opaque","retire"))refused(level,root.resolve(control),control);
            System.out.println("ResidentCorpseDryContactTest: 750 retained death turns, 180 cold Anvil reopens; 5 active species/7 NoAI, all berry ages/web, signed neutral walls/corner/ceiling, unchanged RNG/fall/contact lifecycle, 5 refusal/removal controls");
        }finally{try(var f=Files.walk(root)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
