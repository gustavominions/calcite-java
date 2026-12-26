package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native extracted baseTick/voice/LCG witness through actual held, explicitly seeded stock owner. */
public final class ResidentIdleAmbientTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(158,1);
    private static final Vec3 AT=new Vec3(8.5,64,8.5);
    private static final String DIM="minecraft:overworld";
    private record Case(String species,String variant,boolean silent){}
    private static final List<Case> CASES=List.of(new Case("cow","classic",false),new Case("cow","moody",false),
            new Case("pig","classic",false),new Case("pig","big",false),new Case("pig","mini",false),
            new Case("chicken","classic",false),new Case("chicken","picky",false),new Case("mooshroom","classic",false),
            new Case("sheep","classic",false),new Case("zombie","classic",false),
            new Case("blaze","classic",false),new Case("blaze","classic",true));
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(Case c,double vx){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+c.species()));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(AT.x(),AT.y(),AT.z()));f.put("Motion",vec(vx,0,0));f.put("NoAI",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));
        if(c.silent())f.put("Silent",new ByteTag((byte)1));
        if(Set.of("cow","pig","chicken").contains(c.species()))f.put("sound_variant",new StringTag("minecraft:"+c.variant()));
        if(c.species().equals("chicken"))f.put("EggLayTime",new IntTag(6000));
        return new CompoundTag(f);
    }
    private static LiveItemPhysics physics(TicketedStockLevel level)throws IOException{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("idle terrain edit");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(calcite.game.BlockPos p,int n){throw new AssertionError("idle drops");}
            public void event(calcite.game.BlockPos p,int id,int data){throw new AssertionError("idle event");}
            public void sound(calcite.game.BlockPos p,String sound){throw new AssertionError("idle fluid sound");}
            public void blockChanged(calcite.game.BlockPos p){throw new AssertionError("idle changed");}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        return physics;
    }
    private record Cut(LiveItemEntities owner,LiveBlockPublications publication){}
    private static Cut open(TicketedStockLevel level,ItemEntityAnvil disk,int i,boolean bind,boolean seeded)throws Exception{
        var o=new LiveItemEntities(physics(level),disk,new StockEntityIds(),UUID::randomUUID);
        if(seeded)o.bindBodySeeds(new RegionCounters.Seeds(i*198719L+38801L,0),()->0L);
        var pub=new LiveBlockPublications();var soundSeeds=pub.soundSeeds(DIM);
        if(bind)o.bindResidentIdleAmbient(s->pub.residentIdleAmbient(DIM,s,soundSeeds.getAsLong()));
        o.sunBurning(()->false);o.activate(COL);
        return new Cut(o,pub);
    }
    private static void tick(LiveItemEntities o,int t)throws Exception{o.tick(List.of(COL),Map.of(COL,1L),t,2);}
    private static String trace(Cut c,int i,int t,int[] sounds)throws Exception{
        var packets=c.publication().drain();
        long state=c.owner().bodyRandomState(BODY).orElseThrow().seed();
        var prefix=i+":"+t+":"+state+":";
        if(packets.isEmpty())return prefix+"-";
        eq(packets.size(),1);var p=packets.getFirst();
        eq(p.dimension(),DIM);eq(p.effect(),AT);eq(p.radius(),16.0);
        eq(p.column(),COL);eq(p.except(),-1);
        var decoded=(PlaySoundPackets.At)PlaySoundPackets.decode(p.body());
        var kind=ResidentIdleAmbient.stock("minecraft:"+CASES.get(i).species(),"minecraft:"+CASES.get(i).variant());
        check(kind!=null,"pinned sound missing");
        eq(decoded.holder(),new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(kind.name())));
        eq(decoded.position(),PlaySoundPackets.Position.fromBlocks(AT.x(),AT.y(),AT.z()));
        check(Arrays.equals(p.body(),decoded.encode()),"exact wire roundtrip");
        // Positional audience is independent of entity/chunk tracking;
        // one publication supplies every eligible near viewer.
        eq(LiveBlockPublications.packetsFor(packets,(d,c0,l)->false,(d,a,r)->true).size(),1);
        eq(LiveBlockPublications.packetsFor(packets,(d,c0,l)->true,(d,a,r)->false).size(),0);
        sounds[0]++;
        return prefix+kind.name().substring("minecraft:".length())+":"+decoded.source().ordinal()+":"
                +Integer.toUnsignedString(Float.floatToRawIntBits(decoded.volume()))+":"
                +Integer.toUnsignedString(Float.floatToRawIntBits(decoded.pitch()))+":"+decoded.seed();
    }
    private static void run(TicketedStockLevel level,Path path,int i,List<String> expected,int[] sounds,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(CASES.get(i),0)),0,()->{});
        var c=open(level,disk,i,!old,true);var o=c.owner();
        for(int t=1;t<=400;t++){
            tick(o,t);eq(o.mobViews().getFirst().position(),AT);eq(trace(c,i,t,sounds),expected.get(i*400+t-1));
        }
        o.flush(400,()->{});
        var f=disk.read(COL).entities().getFirst().children();
        check(!f.containsKey("ambient_sound_time")&&!f.containsKey("AmbientSoundTime"),"transient timer serialized");
        if(CASES.get(i).species().equals("chicken"))eq(f.get("EggLayTime"),new IntTag(5600));
        // Native constructor RNG and transient ambient timer start anew
        // on a physical owner reopen using the new admission's seeded body.
        var again=open(level,new ItemEntityAnvil(path),i,true,true);
        for(int t=1;t<=20;t++){tick(again.owner(),t);eq(trace(again,i,t,new int[1]),expected.get(i*400+t-1));}
    }
    private static void refusal(TicketedStockLevel level,Path root)throws Exception{
        for(int mode=0;mode<3;mode++){
            var disk=new ItemEntityAnvil(root.resolve("refuse-"+mode));
            disk.initializeIfAbsent(COL,List.of(row(CASES.get(8),mode==2?.001:0)),0,()->{});
            var c=open(level,disk,8,mode!=0,mode!=1);
            var before=c.owner().bodyRandomState(BODY);
            for(int t=1;t<=200;t++){
                tick(c.owner(),t);eq(c.publication().drain().size(),0);
            }
            // The unsupported initial nonzero motion is snapped by NoAI,
            // but later zero motion must not restart a missing ambient timer.
            eq(c.owner().bodyRandomState(BODY),before);
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var in=Objects.requireNonNull(ResidentIdleAmbientTest.class.getResourceAsStream("resident-idle-ambient-0a957126.tsv"));
            var read=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            expected=read.lines().toList();
        }
        eq(expected.size(),4800);
        Path root=Files.createTempDirectory("resident-idle-ambient");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var sounds=new int[1];boolean old=Arrays.asList(args).contains("--old-owner-probe");
            for(int i=0;i<(old?1:CASES.size());i++)run(level,root.resolve("case-"+i),i,expected,sounds,old);
            if(!old)refusal(level,root);
            System.out.println("ResidentIdleAmbientTest: "+expected.size()+" exact native body-draw ticks and "+sounds[0]+" actual positional sound publications, 12 physical reopens, 600 withheld-scope ticks");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
