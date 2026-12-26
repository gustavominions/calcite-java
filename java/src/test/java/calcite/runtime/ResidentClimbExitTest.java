package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** CAL-3242: exact ordinary airborne clamp before a proven unblocked dry climbable exit. */
public final class ResidentClimbExitTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(0,47);
    private static final String[] TYPES={"cow","mooshroom","pig","sheep"};
    private static final float[] WIDTH={.9F,.9F,.9F,.9F},HEIGHT={1.4F,1.4F,.9F,1.3F};
    private static final String[] VINES={"vine","weeping_vines","weeping_vines_plant","twisting_vines","twisting_vines_plant","cave_vines","cave_vines_plant"};
    private static final String LADDER="ladder[facing=north,waterlogged=false]";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private record Case(Vec3 feet,Vec3 delta){}
    private static final List<Case> CASES=List.of(
            new Case(new Vec3(8.5,64.05,8.5),new Vec3(.0029,-.6,-.0029)),
            new Case(new Vec3(8.95,64.25,8.5),new Vec3(.8,-.003,.25)),
            new Case(new Vec3(8.05,64.25,8.95),new Vec3(-.9,-.6,.8)),
            new Case(new Vec3(8.5,64.9,8.5),new Vec3(.4,.25,-.4)),
            new Case(new Vec3(8.5,64.125,8.125),new Vec3(0,-.15,0)));
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static void raw(double got,double want,String why){eq(Double.doubleToRawLongBits(got),Double.doubleToRawLongBits(want),why);}
    private static void raw(Vec3 got,Vec3 want,String why){raw(got.x(),want.x(),why+" x");raw(got.y(),want.y(),why+" y");raw(got.z(),want.z(),why+" z");}
    private static LiveItemPhysics physics(TicketedStockLevel level)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain mutation");});
        var fluid=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var p=new LiveItemPhysics(level,shapes,-64,320,play,false,true);p.residentFluids(new LiveFluidCurrents(play,fluid));return p;
    }
    private static int state(String name){
        int b=name.indexOf('[');if(b<0)return REG.blockStates().decode(new StringTag("minecraft:"+name));
        var props=new LinkedHashMap<String,Tag>();
        for(var pair:name.substring(b+1,name.length()-1).split(",")){var f=pair.split("=");props.put(f[0],new StringTag(f[1]));}
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name.substring(0,b)),"properties",new CompoundTag(props))));
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag row(int species,Case c,boolean noGravity,boolean noAI){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+TYPES[species]));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(c.feet()));f.put("Motion",vec(c.delta()));f.put("Health",new FloatTag(4));f.put("fall_distance",new DoubleTag(7.5));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));if(noAI)f.put("NoAI",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(LiveItemPhysics p,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(p,disk,new StockEntityIds(),UUID::randomUUID);o.activate(COL);return o;
    }
    private static Map<String,Tag> saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static double bits(String s){return Double.longBitsToDouble(Long.parseUnsignedLong(s));}
    private static Vec3 vector(String[] f,int n){return new Vec3(bits(f[n]),bits(f[n+1]),bits(f[n+2]));}
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,String[] f,String why)throws Exception{
        var m=o.mobViews().stream().filter(v->BODY.equals(v.uuid())).findFirst().orElseThrow();
        raw(m.position(),vector(f,4),why+" position");raw(m.velocity(),vector(f,7),why+" carry");
        eq(m.ground(),false,why+" no ground");eq(m.health(),4f,why+" no damage");
        var fields=saved(disk);raw(SavedBodyMotion.vector(fields.get("Pos")),vector(f,4),why+" Anvil pos");
        raw(SavedBodyMotion.vector(fields.get("Motion")),vector(f,7),why+" Anvil carry");
        raw(((DoubleTag)fields.get("fall_distance")).value(),bits(f[10]),why+" Anvil fall");
        eq(o.loadedColumns(),Set.of(COL),why+" no new owner");
    }
    private static Vec3 clamped(Vec3 v){
        double most=(double).15F;
        return new Vec3(Math.clamp(snap(v.x()),-most,most),Math.max(snap(v.y()),-most),Math.clamp(snap(v.z()),-most,most));
    }
    private static double snap(double v){return (Math.abs(v)<.003?0:v)+0.0;}
    private static void scene(TicketedStockLevel level,LiveItemPhysics p,Path dir,int species,int i,boolean noGravity,String block,List<String[]> rows,boolean old)throws Exception{
        var c=CASES.get(i);var blocks=level.editable(COL).orElseThrow().world();
        blocks.setBlock(8,64,8,state(block));
        if(block.equals(LADDER))blocks.setBlock(8,64,9,state("stone"));
        try{
            var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(species,c,noGravity,false)),0,()->{});
            var o=open(p,disk);String label=TYPES[species]+"/"+block+"/"+i+"/"+noGravity;
            int start=((species*5+i)*2+(noGravity?1:0))*2;
            if(!old){
                var w=p.simpleDryClimbExit(c.feet(),WIDTH[species],HEIGHT[species],clamped(c.delta()));
                eq(w!=null,true,label+" physical unblocked exit witness");
                raw(w.position(),vector(rows.get(start),4),label+" collision receipt");
            }
            o.tick(List.of(COL),1,2);o.flush(1,()->{});verify(o,disk,rows.get(start),label+" native first turn");
            // Remove the prior climbable for a genuinely all-air next
            // move; no new step/wall/inside behavior is inferred.
            blocks.setBlock(8,64,8,0);blocks.setBlock(8,64,9,0);
            if(i==4||block.equals("vine")){
                o.unload(COL);disk=new ItemEntityAnvil(dir);o=open(p,disk);
                verify(o,disk,rows.get(start),label+" physical reopen");
            }
            o.tick(List.of(COL),2,2);o.flush(2,()->{});verify(o,disk,rows.get(start+1),label+" air continuation");
        }finally{blocks.setBlock(8,64,8,0);blocks.setBlock(8,64,9,0);}
    }
    private static void geometryRefusal(TicketedStockLevel level,LiveItemPhysics p,String kind)throws Exception{
        var blocks=level.editable(COL).orElseThrow().world();
        var c=kind.equals("inside")?new Case(new Vec3(8.5,64.5,8.5),new Vec3(0,-.6,0)):CASES.get(0);
        blocks.setBlock(8,64,8,state(switch(kind){case "wet"->"ladder[facing=north,waterlogged=true]";case "scaffold"->"scaffolding";default->"vine";}));
        if(kind.equals("solid"))blocks.setBlock(8,65,8,state("stone"));
        if(kind.equals("web"))blocks.setBlock(9,64,9,state("cobweb"));
        try{eq(p.simpleDryClimbExit(c.feet(),WIDTH[0],HEIGHT[0],clamped(c.delta())),null,kind+" refused exit");}
        finally{blocks.setBlock(8,64,8,0);blocks.setBlock(8,65,8,0);blocks.setBlock(9,64,9,0);}
    }
    private static void ownerRefusal(TicketedStockLevel level,LiveItemPhysics p,Path dir,String kind)throws Exception{
        var c=CASES.get(0);var blocks=level.editable(COL).orElseThrow().world();blocks.setBlock(8,64,8,state("vine"));
        try{
            var f=new LinkedHashMap<>(row(0,c,true,kind.equals("noai")).children());
            if(kind.equals("attributes"))f.put("attributes",new ListTag(10,List.of()));
            var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(f));
            if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(0,48)),
                    "Pos",vec(new Vec3(6.5,68,6.5)),"Motion",vec(new Vec3(0,0,0)))));
            if(kind.equals("peer")){
                var peer=new LinkedHashMap<>(row(0,new Case(new Vec3(7,64.05,7),new Vec3(0,0,0)),true,true).children());
                peer.put("UUID",LiveItemEntities.uuidTag(new UUID(0,49)));rows.add(new CompoundTag(peer));
            }
            var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,rows,0,()->{});var o=open(p,disk);
            o.tick(List.of(COL),1,2);o.flush(1,()->{});
            var m=o.mobViews().stream().filter(v->BODY.equals(v.uuid())).findFirst().orElseThrow();
            // Do not claim this legacy path is native parity. Verify the
            // new bounded entry never widens it.
            Vec3 expected=kind.equals("noai")?c.feet():new Vec3(c.feet().x()+c.delta().x()*.5,c.feet().y()+c.delta().y(),c.feet().z()+c.delta().z()*.5);
            raw(m.position(),expected,kind+" existing fallback");
        }finally{blocks.setBlock(8,64,8,0);}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentClimbExitTest.class.getResourceAsStream("resident-climb-exit-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),80,"native rows");var root=Files.createTempDirectory("resident-climb-exit");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var p=physics(level);
            if(args.length>0){scene(level,p,root.resolve("old"),0,0,false,"vine",rows,true);return;}
            for(int s=0;s<TYPES.length;s++)for(boolean noGravity:List.of(false,true)){
                for(String vine:VINES)for(int i=0;i<4;i++)scene(level,p,root.resolve(s+"-"+vine+"-"+i+"-"+noGravity),s,i,noGravity,vine,rows,false);
                scene(level,p,root.resolve(s+"-ladder-"+noGravity),s,4,noGravity,LADDER,rows,false);
            }
            for(var kind:List.of("wet","scaffold","inside","solid","web"))geometryRefusal(level,p,kind);
            for(var kind:List.of("attributes","opaque","peer","noai"))ownerRefusal(level,p,root.resolve(kind),kind);
            System.out.println("ResidentClimbExitTest: 232 physical native clamp exits, 232 subsequent ordinary air turns, 40 Anvil reopens, four species/eight climbables/both gravity flags, nine conservative controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
