package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** The late growth clocks of an entered, immobile ordinary corpse finish until removal. */
public final class ResidentCorpseGrowthTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(981,1),PLAYER=new UUID(981,2);
    private static final Vec3 AT=new Vec3(8.5,75,8.5),FAR=new Vec3(8.5,75,43.5);
    private static final String[] TYPES={"cow","mooshroom","pig","sheep","chicken"};
    private static final String[] FOODS={"wheat","wheat","carrot","wheat","wheat_seeds"};
    private static final int PARTICLE=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"level_particles");
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static CompoundTag row(int type,int mode){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+TYPES[type]));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z()))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("Health",new FloatTag(1));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Age",new IntTag(-2000));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(mode==3)f.put("AgeLocked",new ByteTag((byte)1));
        if(type==4)f.put("EggLayTime",new IntTag(5));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,int type,int mode)throws Exception{
        var o=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,false,false),disk,new StockEntityIds(),UUID::randomUUID);
        o.bindBodySeeds(new RegionCounters.Seeds((type*4L+mode)*198719L+38801L,0),()->0L);
        o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){return o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();}
    private static Map<String,Tag> saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static int particles(List<byte[]> packets,List<AnimalGrowth.Particle> want,String label)throws Exception{
        var got=new ArrayList<PlayParticlePackets.Update>();
        for(var packet:packets)if(new PacketReader(packet).varInt()==PARTICLE)got.add(PlayParticlePackets.decode(packet));
        eq(got.size(),want.size(),label+" packet count");
        for(int i=0;i<got.size();i++){
            var p=got.get(i);var e=want.get(i);var type=switch(e.effect()){
                case HAPPY_VILLAGER->PlayParticlePackets.Type.HAPPY_VILLAGER;
                case PAUSE_MOB_GROWTH->PlayParticlePackets.Type.PAUSE_MOB_GROWTH;
                case RESET_MOB_GROWTH->PlayParticlePackets.Type.RESET_MOB_GROWTH;
            };
            eq(p,new PlayParticlePackets.Update(new PlayParticlePackets.Particle(type,PlayParticlePackets.Simple.INSTANCE),
                    false,false,e.at().x(),e.at().y(),e.at().z(),0,0,0,0,0,0,1,PlayParticlePackets.Randomization.DEFAULT),label+" particle");
        }
        return got.size();
    }
    private static List<AnimalGrowth.Particle> expected(String row){
        if(row.equals("none"))return List.of();
        var out=new ArrayList<AnimalGrowth.Particle>();
        for(var p:row.split(";")){
            var f=p.split(",");
            out.add(new AnimalGrowth.Particle(AnimalGrowth.Effect.valueOf(f[0].toUpperCase(Locale.ROOT)),new Vec3(
                    Double.longBitsToDouble(Long.parseUnsignedLong(f[1])),Double.longBitsToDouble(Long.parseUnsignedLong(f[2])),
                    Double.longBitsToDouble(Long.parseUnsignedLong(f[3])))));
        }
        return out;
    }
    private static LiveItemEntities die(TicketedStockLevel level,ItemEntityAnvil disk,int type,int mode)throws Exception{
        disk.initializeIfAbsent(COL,List.of(row(type,mode)),0,()->{});
        var o=open(level,disk,type,mode);
        if(mode==0||mode==2){
            var food=new Stack(StockItemData.id("minecraft:"+FOODS[type]),1,List.of());
            eq(o.feedMob(target(o),food,PLAYER),AnimalGrowth.Feeding.FED_BABY,"actual accepted feed");
        }
        if(mode!=0)eq(o.useGoldenDandelion(target(o))!=null,true,"actual accepted age lock");
        o.mobDrowned(target(o)); // environmental lethal hit, no gear or mob drops
        eq(o.mobViews().getFirst().health(),0f,"lethal ordinary owner damage");
        return o;
    }
    private static int scene(TicketedStockLevel level,Path dir,PinnedVanillaRegistrySnapshot registry,int type,int mode,List<String[]> rows)throws Exception{
        var disk=new ItemEntityAnvil(dir);var o=die(level,disk,type,mode);
        var near=new LiveResidentMobTracker(registry);var far=new LiveResidentMobTracker(registry);
        near.refresh(o,AT,10,c->true);far.refresh(o,FAR,10,c->true);
        String label=TYPES[type]+"/"+mode;
        int pos=(type*4+mode)*21,count=0;
        eq(o.bodyRandomState(BODY).orElseThrow().seed(),Long.parseLong(rows.get(pos)[4]),label+" late entry RNG");
        for(int t=1;t<=20;t++){
            o.tick(List.of(COL),t,2);o.flush(t,()->{});
            var f=rows.get(pos+t);eq(Integer.parseInt(f[2]),t,label);
            if(t==20){
                eq(f[3],"removed",label);eq(o.mobViews().size(),0,label);eq(disk.read(COL).entities().size(),0,label);
                particles(near.refresh(o,AT,10,c->true),List.of(),label+" final removal");
                particles(far.refresh(o,FAR,10,c->true),List.of(),label+" final far");
                continue;
            }
            var m=o.mobViews().getFirst();var fields=saved(disk);var want=expected(f[5]);
            eq(m.position(),AT,label);eq(m.health(),0f,label);eq(m.growthParticles(),want,label+" t"+t+" native effects");
            eq(fields.get("Age"),new IntTag(Integer.parseInt(f[3])),label+" frozen age");
            eq(fields.get("DeathTime"),new ShortTag((short)t),label+" death time");
            eq(fields.get("ForcedAge"),new IntTag(mode==0||mode==2?200:0),label+" forced age");
            eq(fields.get("AgeLocked"),new ByteTag((byte)(mode==1||mode==2?1:0)),label+" lock");
            eq(o.bodyRandomState(BODY).orElseThrow().seed(),Long.parseLong(f[4]),label+" t"+t+" body RNG");
            eq(o.views().size(),0,label+" no drops");eq(o.orbViews().size(),0,label+" no XP");
            if(type==4)eq(fields.get("EggLayTime"),new IntTag(5),label+" dead egg clock");
            count+=particles(near.refresh(o,AT,10,c->true),want,label+" near");
            particles(far.refresh(o,FAR,10,c->true),List.of(),label+" far");
        }
        return count;
    }
    private static void reopen(TicketedStockLevel level,Path dir,int type,int mode)throws Exception{
        var disk=new ItemEntityAnvil(dir);var o=die(level,disk,type,mode);
        o.tick(List.of(COL),1,2);o.flush(1,()->{});o.unload(COL);
        // Existing native persisted fields don't carry transient particle
        // clocks (body construction is fresh after reload).
        var other=open(level,new ItemEntityAnvil(dir),type,mode);var before=other.bodyRandomState(BODY).orElseThrow();
        other.tick(List.of(COL),2,2);other.flush(2,()->{});
        eq(other.mobViews().getFirst().growthParticles(),List.of(),"transient clock restored erroneously");
        eq(other.bodyRandomState(BODY).orElseThrow(),before,"reopen body RNG");
        eq(saved(disk).get("DeathTime"),new ShortTag((short)2),"reloaded corpse remains");
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentCorpseGrowthTest.class.getResourceAsStream("resident-corpse-growth-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),420,"native rows");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        var root=Files.createTempDirectory("corpse-growth");int count=0;
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            for(int type=0;type<5;type++)for(int mode=0;mode<4;mode++){
                count+=scene(level,root.resolve(type+"-"+mode),registry,type,mode,rows);
                reopen(level,root.resolve("reopen-"+type+"-"+mode),type,mode);
            }
            eq(count,200,"native count"); // 5 × (5 forced + 10 lock + 15 combined + 10 unlock)
            System.out.println("ResidentCorpseGrowthTest: five stock species, 380 entered corpse turns, 20 removals, 200 ordered native growth particles/body RNG plus near/far packet checks, 20 transient-clock Anvil reopens");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
