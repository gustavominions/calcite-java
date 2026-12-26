package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Retained dry stock NoAI blaze/chicken: native pre-snap versus post-snap fall control. */
public final class ResidentNoAiCorpseWingsTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(741,1);
    private record Case(Vec3 delta,boolean ground){}
    private static final List<Case> CASES=List.of(
            new Case(new Vec3(.0029,-.0049,-.003),false),new Case(new Vec3(.003,-.003,.00299),false),
            new Case(new Vec3(-.003,-.00299,.125),false),new Case(new Vec3(.4,-.125,-.25),false),
            new Case(new Vec3(.003,.003,-.003),false),new Case(new Vec3(-0.0,-.005,0.0),false),
            new Case(new Vec3(-.003,-.125,.0029),true),new Case(new Vec3(.0029,.00299,-.00299),true),
            new Case(new Vec3(.2,0,-.2),false));
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static void raw(Vec3 got,Vec3 want,String why){
        eq(Double.doubleToRawLongBits(got.x()),Double.doubleToRawLongBits(want.x()),why+" x");
        eq(Double.doubleToRawLongBits(got.y()),Double.doubleToRawLongBits(want.y()),why+" y");
        eq(Double.doubleToRawLongBits(got.z()),Double.doubleToRawLongBits(want.z()),why+" z");
    }
    private static Vec3 at(Case c){return new Vec3(8.5,c.ground()?64:75,8.5);}
    private static double fall(Case c){return c.ground()?0:3.25;}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(int species,Case c,boolean noGravity,boolean noAi,int death){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(species==0?"minecraft:blaze":"minecraft:chicken"));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(at(c)));f.put("Motion",vec(c.delta()));f.put("Health",new FloatTag(0));
        f.put("OnGround",new ByteTag((byte)(c.ground()?1:0)));f.put("fall_distance",new DoubleTag(fall(c)));
        f.put("NoAI",new ByteTag((byte)(noAi?1:0)));f.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        f.put("DeathTime",new ShortTag((short)death));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(species==1){f.put("Age",new IntTag(0));f.put("EggLayTime",new IntTag(1));}
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain mutation");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(calcite.game.BlockPos p,int limit){throw new AssertionError();}
            public void event(calcite.game.BlockPos p,int type,int data){throw new AssertionError();}
            public void sound(calcite.game.BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(calcite.game.BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        o.bindBodySeeds(new RegionCounters.Seeds(741L,0),()->0L);o.activate(COL);return o;
    }
    private static CompoundTag saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,int species,Case c,boolean noGravity,Vec3 delta,int t,double distance,String why)throws Exception{
        var m=o.mobViews().stream().filter(v->v.uuid().equals(BODY)).findFirst().orElseThrow();var f=saved(disk).children();
        raw(m.position(),at(c),why+" held pos");raw(m.velocity(),delta,why+" held delta");eq(m.ground(),c.ground(),why+" ground");
        eq(m.health(),0f,why+" dying");eq(m.noGravity(),noGravity,why+" noGravity");
        raw(SavedBodyMotion.vector(f.get("Pos")),at(c),why+" saved pos");raw(SavedBodyMotion.vector(f.get("Motion")),delta,why+" saved delta");
        eq(f.get("fall_distance"),new DoubleTag(distance),why+" fall");
        eq(f.get("DeathTime"),new ShortTag((short)t),why+" death time");
        eq(f.get("OnGround"),new ByteTag((byte)(c.ground()?1:0)),why+" on ground");
        if(species==1)eq(f.get("EggLayTime"),new IntTag(1),why+" dead egg clock");
        eq(o.views().size(),0,why+" no item effects");
    }
    private static Vec3 expected(String[] f){
        return new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(f[3])),
                Double.longBitsToDouble(Long.parseUnsignedLong(f[4])),Double.longBitsToDouble(Long.parseUnsignedLong(f[5])));
    }
    private static void scene(TicketedStockLevel level,Path path,int species,int n,boolean noGravity,List<String[]> rows)throws Exception{
        var c=CASES.get(n);var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(species,c,noGravity,true,0)),0,()->{});
        var o=open(level,disk);var rng=o.bodyRandomState(BODY).orElseThrow();
        String why=species+"/"+n+"/"+noGravity;
        for(int t=1;t<=8;t++){
            var f=rows.get((species*CASES.size()+n)*8+t-1);eq(f[0],Integer.toString(species),why);eq(f[1],Integer.toString(n),why);eq(f[2],Integer.toString(t),why);
            o.tick(List.of(COL),t,2);o.flush(t,()->{});
            verify(o,disk,species,c,noGravity,expected(f),t,fall(c),why+" turn "+t);
            eq(o.bodyRandomState(BODY).orElseThrow(),rng,why+" no body RNG");
            if(t==4){
                o.unload(COL);disk=new ItemEntityAnvil(path);o=open(level,disk);rng=o.bodyRandomState(BODY).orElseThrow();
                verify(o,disk,species,c,noGravity,expected(f),t,fall(c),why+" real reopen");
            }
        }
    }
    private static void refused(TicketedStockLevel level,Path path,int species,String kind)throws Exception{
        boolean ground=kind.equals("positiveFall");var c=new Case(new Vec3(.0029,-.0049,-.003),ground);
        var f=new LinkedHashMap<>(row(species,c,true,!kind.equals("active"),kind.equals("retire")?19:0).children());
        if(kind.equals("attrs"))f.put("attributes",new ListTag(10,List.of()));
        if(kind.equals("baby"))f.put("Age",new IntTag(-10));
        if(kind.equals("jockey"))f.put("IsChickenJockey",new ByteTag((byte)1));
        if(kind.equals("variant"))f.put("variant",new StringTag("example:custom"));
        if(ground)f.put("fall_distance",new DoubleTag(4));
        var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(f));
        if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(741,2)),
                "Pos",vec(new Vec3(7,79,7)),"Motion",vec(new Vec3(0,0,0)))));
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,rows,0,()->{});
        var o=open(level,disk);var before=o.mobViews().stream().filter(v->v.uuid().equals(BODY)).findFirst().orElseThrow();
        o.tick(List.of(COL),1,2);o.flush(1,()->{});
        if(kind.equals("retire")){eq(o.mobViews().size(),0,kind);eq(disk.read(COL).entities().size(),0,kind);}
        else verify(o,disk,species,c,true,before.velocity(),1,ground?4:fall(c),kind+" conservative refusal");
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentNoAiCorpseWingsTest.class.getResourceAsStream("resident-noai-corpse-wings-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),144,"native projection");
        var root=Files.createTempDirectory("resident-noai-corpse-wings");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var blocks=level.editable(COL).orElseThrow().world();int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){blocks.setBlock(x,62,z,stone);blocks.setBlock(x,63,z,stone);}
            for(int species=0;species<2;species++){
                for(int n=0;n<CASES.size();n++)for(boolean noGravity:List.of(false,true))scene(level,root.resolve(species+"-"+n+"-"+noGravity),species,n,noGravity,rows);
                for(var kind:List.of("active","attrs","opaque","positiveFall","retire"))refused(level,root.resolve(species+"-"+kind),species,kind);
                if(species==1)for(var kind:List.of("baby","jockey","variant"))refused(level,root.resolve(species+"-"+kind),species,kind);
                int water=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water"));
                blocks.setBlock(8,75,8,water);
                refused(level,root.resolve(species+"-wet"),species,"wet");
                blocks.setBlock(8,75,8,0);
            }
            System.out.println("ResidentNoAiCorpseWingsTest: 288 native raw delta turns, blaze pre-snap and chicken post-snap, 36 physical Anvil reopens, 15 conservative refusal/removal controls, no body RNG/egg/flight effects");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
