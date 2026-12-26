package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Native chicken_step/laid_after interleaved with base_tick_end on a held seeded stock body. */
public final class ResidentEggAmbientTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(159,1);
    private static final Vec3 AT=new Vec3(8.5,64,8.5);
    private static final String DIM="minecraft:overworld";
    private record Case(long base,int delay,String variant,String voice,boolean silent){}
    private static final List<Case> CASES=List.of(
            new Case(5,26,"temperate","classic",false),new Case(6,51,"warm","picky",false),
            new Case(5,1,"cold","classic",false),new Case(6,2,"temperate","picky",false),
            new Case(5,26,"warm","classic",true),new Case(6,51,"cold","picky",true));
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(Case c){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:chicken"));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(AT.x(),AT.y(),AT.z()));f.put("Motion",vec(0,0,0));f.put("NoAI",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("variant",new StringTag("minecraft:"+c.variant()));f.put("sound_variant",new StringTag("minecraft:"+c.voice()));
        f.put("EggLayTime",new IntTag(c.delay()));
        if(c.silent())f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemPhysics physics(TicketedStockLevel level)throws IOException{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain mutation");});
        var fluid=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected fluid drops");}
            public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected fluid event");}
            public void sound(BlockPos p,String s){throw new AssertionError("unexpected fluid sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected fluid edit");}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluid));return physics;
    }
    private record Cut(LiveItemEntities owner,LiveBlockPublications publications){}
    private static Cut open(TicketedStockLevel level,ItemEntityAnvil disk,Case c,boolean seed,boolean sink)throws Exception{
        var o=new LiveItemEntities(physics(level),disk,new StockEntityIds(),UUID::randomUUID);
        if(seed)o.bindBodySeeds(new RegionCounters.Seeds(c.base()*198719L+38801L,0),()->0L);
        var p=new LiveBlockPublications();var seeds=p.soundSeeds(DIM);
        if(sink)o.bindResidentIdleAmbient(s->p.residentIdleAmbient(DIM,s,seeds.getAsLong()));
        o.activate(COL);return new Cut(o,p);
    }
    private static void tick(LiveItemEntities o,int t)throws Exception{o.tick(List.of(COL),Map.of(COL,1L),t,2);}
    private static int compareSounds(Cut cut,String expected)throws Exception{
        var packets=cut.publications().drain();String[] want=expected.equals("-")?new String[0]:expected.split(";");
        eq(packets.size(),want.length);
        for(int i=0;i<want.length;i++){
            var p=packets.get(i);eq(p.dimension(),DIM);eq(p.effect(),AT);eq(p.radius(),16.0);eq(p.column(),COL);eq(p.except(),-1);
            var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(p.body());eq(sound.position(),PlaySoundPackets.Position.fromBlocks(AT.x(),AT.y(),AT.z()));
            var f=want[i].split(",");
            eq(sound.holder(),new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:"+f[0])));
            eq(sound.source().ordinal(),Integer.parseInt(f[1]));
            eq(Integer.toUnsignedString(Float.floatToRawIntBits(sound.volume())),f[2]);
            eq(Integer.toUnsignedString(Float.floatToRawIntBits(sound.pitch())),f[3]);
            eq(sound.seed(),Long.parseLong(f[4]));check(Arrays.equals(p.body(),sound.encode()),"wire roundtrip");
            eq(LiveBlockPublications.packetsFor(List.of(p),(d,c,l)->false,(d,a,r)->true).size(),1);
        }
        return packets.size();
    }
    private static CompoundTag saved(ItemEntityAnvil disk,UUID uuid)throws IOException{
        return disk.read(COL).entities().stream().filter(r->uuid.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void compareDrop(TicketedStockLevel level,ItemEntityAnvil disk,Cut cut,Case c,String[] f,int t)throws Exception{
        var o=cut.owner();eq(o.views().size(),1);var a=o.views().getFirst();eq(a.entity(),2);
        eq(a.stack().item(),StockItemData.id(f[4]));eq(a.stack().count(),1);eq(a.position(),AT);
        var d=f[6].split(",");eq(a.uuid(),new UUID(Long.parseLong(d[0]),Long.parseLong(d[1])));
        eq(Integer.toUnsignedString(Float.floatToRawIntBits(a.yaw())),d[2]);
        eq(Long.toUnsignedString(Double.doubleToRawLongBits(a.velocity().x())),d[3]);
        eq(Long.toUnsignedString(Double.doubleToRawLongBits(a.velocity().y())),d[4]);
        eq(Long.toUnsignedString(Double.doubleToRawLongBits(a.velocity().z())),d[5]);
        eq(o.bodyRandomState(a.uuid()).orElseThrow().seed(),Long.parseLong(d[6]));
        o.flush(t,()->{});var chicken=saved(disk,BODY).children();
        eq(chicken.get("EggLayTime"),new IntTag(Integer.parseInt(f[3])));
        var dropped=saved(disk,a.uuid()).children();eq(dropped.get("PickupDelay"),new ShortTag((short)10));
        check(!chicken.containsKey("BodyRandom")&&!chicken.containsKey("AmbientSoundTime"),"transient RNG/clock saved");
        // Independent physical re-admission preserves both rows, but its body RNG is a fresh constructor.
        var reopen=open(level,disk,c,true,true).owner();eq(reopen.mobViews().getFirst().uuid(),BODY);
        eq(reopen.views().getFirst().uuid(),a.uuid());eq(reopen.views().getFirst().stack(),a.stack());
        eq(reopen.views().getFirst().position(),a.position());eq(reopen.views().getFirst().velocity(),a.velocity());
        reopen.flush(t+1,()->{});eq(saved(disk,BODY).children(),chicken);
    }
    private static int run(TicketedStockLevel level,Path path,int index,List<String> expected)throws Exception{
        var c=CASES.get(index);var disk=new ItemEntityAnvil(path);
        disk.initializeIfAbsent(COL,List.of(row(c)),0,()->{});
        var cut=open(level,disk,c,true,true);var o=cut.owner();int heard=0,eggs=0;
        String[] last=null;
        for(int t=1;t<=240;t++){
            tick(o,t);var f=expected.get(index*240+t-1).split("\\|",-1);last=f;
            eq(f[0],Integer.toString(index));eq(f[1],Integer.toString(t));
            eq(o.mobViews().getFirst().position(),AT);
            eq(o.bodyRandomState(BODY).orElseThrow().seed(),Long.parseLong(f[2]));
            heard+=compareSounds(cut,f[5]);
            var view=o.mobViews().getFirst();eq(view.eggSound(),null); // no duplicate tracker sound
            if(!f[4].equals("-")){eggs++;compareDrop(level,disk,cut,c,f,t);}
            eq(view.eggSequence(),c.silent()?0L:(long)eggs);
        }
        eq(eggs,1);o.flush(240,()->{});
        eq(saved(disk,BODY).children().get("EggLayTime"),new IntTag(Integer.parseInt(last[3])));
        return heard;
    }
    private static void defaultControls(TicketedStockLevel level,Path root)throws Exception{
        for(boolean seeded:List.of(false,true)){
            var c=CASES.get(2);var disk=new ItemEntityAnvil(root.resolve("fallback-"+seeded));
            disk.initializeIfAbsent(COL,List.of(row(c)),0,()->{});
            var cut=open(level,disk,c,seeded,!seeded);
            tick(cut.owner(),1);eq(cut.publications().drain().size(),0);
            // Default/unsound-sequence scopes keep the existing tracker path.
            var m=cut.owner().mobViews().getFirst();eq(m.eggSequence(),1L);check(m.eggSound()!=null,"missing fallback egg sound");
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var in=Objects.requireNonNull(ResidentEggAmbientTest.class.getResourceAsStream("resident-egg-ambient-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            expected=r.lines().toList();
        }
        eq(expected.size(),1440);var root=Files.createTempDirectory("resident-egg-ambient");int sounds=0;
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            if(args.length>0){run(level,root.resolve("old"),2,expected);return;}
            for(int i=0;i<CASES.size();i++)sounds+=run(level,root.resolve("case-"+i),i,expected);
            defaultControls(level,root);
            System.out.println("ResidentEggAmbientTest: 1440 native body turns, "+sounds+" exact positional sounds, 2 same-turn double publications, 6 exact egg body constructors and physical reopens, 2 default controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
