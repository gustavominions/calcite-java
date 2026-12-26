package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongSupplier;

/** Real held sheep, named stock loot roll, final drop motion and durable RNG state. */
public final class ResidentSheepShearingSequenceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(891,1);
    private static final Vec3 AT=new Vec3(8.5,64,8.5),DROP_AT=new Vec3(8.5,65,8.5);
    private static final String KEY="minecraft:shearing/sheep";
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(int color,int age,boolean shorn){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:sheep"));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(AT));f.put("Motion",vec(new Vec3(0,0,0)));f.put("Health",new FloatTag(8));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Color",new ByteTag((byte)color));f.put("Age",new IntTag(age));f.put("Sheared",new ByteTag((byte)(shorn?1:0)));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,int i,LongSupplier sound)throws Exception{
        var o=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320),disk,new StockEntityIds(),UUID::randomUUID);
        o.bindBodySeeds(new RegionCounters.Seeds(i*198719L+38801L,0),()->0L);
        o.bindMooshroomSoundSeeds(sound);o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){return o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();}
    private static Map<String,Tag> sequences(SavedRandomSequences data){
        return ((CompoundTag)data.packed().children().get("sequences")).children();
    }
    private static void state(SavedRandomSequences data,String[] f){
        var rows=sequences(data);
        eq(rows.keySet(),Set.of(KEY)); // NOT individual per-color sequences
        var source=(LongArrayTag)((CompoundTag)rows.get(KEY)).children().get("source");
        check(Arrays.equals(source.value(),new long[]{Long.parseLong(f[4]),Long.parseLong(f[5])}),"named root state at "+f[1]);
    }
    private static CompoundTag saved(ItemEntityAnvil disk,UUID id)throws IOException{
        return disk.read(COL).entities().stream().filter(r->id.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void compareDrop(LiveItemEntities o,LiveItemEntities.View a,int color,String[] f){
        eq(a.entity(),Integer.parseInt(f[2]));eq(a.uuid(),new UUID(Long.parseLong(f[3]),Long.parseLong(f[4])));
        eq(a.stack().item(),StockItemData.id("minecraft:"+ScalarItemStacks.DyeColor.values()[color].saved()+"_wool"));
        eq(a.stack().count(),1);eq(a.position(),DROP_AT);
        eq(Integer.toUnsignedString(Float.floatToRawIntBits(a.yaw())),f[5]);
        eq(Long.toUnsignedString(Double.doubleToRawLongBits(a.velocity().x())),f[6]);
        eq(Long.toUnsignedString(Double.doubleToRawLongBits(a.velocity().y())),f[7]);
        eq(Long.toUnsignedString(Double.doubleToRawLongBits(a.velocity().z())),f[8]);
        eq(o.bodyRandomState(a.uuid()).orElseThrow().seed(),Long.parseLong(f[9]));
    }
    private static List<LiveItemEntities.View> drops(LiveItemEntities o){
        return o.views().stream().sorted(Comparator.comparingInt(LiveItemEntities.View::entity)).toList();
    }
    private static int run(TicketedStockLevel level,Path path,StockBlockLoot loot,StockBlockLoot detached,
                           SavedRandomSequences data,LongSupplier sounds,List<String[]> rows,int pos,boolean old)throws Exception{
        var f=rows.get(pos);eq(f[0],"shear");int i=Integer.parseInt(f[1]),color=Integer.parseInt(f[2]),count=Integer.parseInt(f[3]);
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(color,0,false)),0,()->{});
        var o=open(level,disk,i,sounds);var target=target(o);eq(target.entity(),1);eq(target.color(),color);
        // Negative existing authenticated scope must not fall back to a random count.
        if(!old){var before=data.packed();eq(o.shearSheep(target,detached),null);eq(o.views().size(),0);eq(data.packed(),before);}
        var sound=old?o.shearSheep(target):o.shearSheep(target,loot);
        check(sound!=null,"missing actual sheep shear");
        state(data,f);
        eq(sound.position(),AT);
        var packet=(PlaySoundPackets.FromEntity)PlaySoundPackets.decode(sound.packet());
        eq(packet.holder(),new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockBreakSoundId("minecraft:entity.sheep.shear")));
        eq(packet.source(),PlaySoundPackets.Source.PLAYERS);eq(packet.entity(),1);eq(packet.volume(),1f);eq(packet.pitch(),1f);
        eq(packet.seed(),Long.parseLong(f[7]));
        check(Arrays.equals(packet.encode(),sound.packet()),"sound wire roundtrip");
        eq(o.bodyRandomState(BODY).orElseThrow().seed(),Long.parseLong(f[6]));check(o.mobViews().getFirst().sheared(),"sheep not sheared");
        var items=drops(o);eq(items.size(),count);
        for(int j=0;j<count;j++)compareDrop(o,items.get(j),color,rows.get(pos+1+j));
        var before=data.packed();eq(o.shearSheep(target,loot),null);eq(data.packed(),before);eq(drops(o),items);
        o.flush(1,()->{});eq(saved(disk,BODY).children().get("Sheared"),new ByteTag((byte)1));
        for(var item:items){
            var persisted=saved(disk,item.uuid()).children();
            eq(persisted.get("PickupDelay"),new ShortTag((short)10));eq(persisted.get("Motion"),vec(item.velocity()));
        }
        var reopened=open(level,disk,i,sounds);
        check(reopened.mobViews().getFirst().sheared(),"lost saved wool state");
        eq(reopened.views().size(),count);
        for(var item:items){
            var next=reopened.views().stream().filter(v->v.uuid().equals(item.uuid())).findFirst().orElseThrow();
            eq(next.velocity(),item.velocity());eq(next.position(),item.position());eq(next.stack(),item.stack());eq(next.yaw(),item.yaw());
        }
        eq(reopened.shearSheep(target(reopened),loot),null);eq(data.packed(),before);
        return count;
    }
    private static void refuses(TicketedStockLevel level,Path path,StockBlockLoot loot,SavedRandomSequences data,int age,boolean shorn)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,List.of(row(0,age,shorn)),0,()->{});
        var o=open(level,disk,0,()->{throw new AssertionError("unexpected sound draw");});
        var before=data.packed();var rng=o.bodyRandomState(BODY);
        eq(o.shearSheep(target(o),loot),null);eq(data.packed(),before);eq(o.bodyRandomState(BODY),rng);eq(o.views().size(),0);
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentSheepShearingSequenceTest.class.getResourceAsStream("resident-sheep-shearing-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),100);
        var base=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var root=Files.createTempDirectory("resident-sheep-sequence");boolean old=args.length>0;int pos=0,drops=0;
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var world=Files.createDirectory(root.resolve("world"));SavedWorldStartTest.setUp(world);
            var sounds=new LiveBlockPublications().soundSeeds("minecraft:overworld");
            String[] last=null;
            for(int half=0;half<2;half++){
                try(var save=SavedWorldStart.open(world)){
                    eq(save.commandSeed(),42L);
                    var owner=save.prepareStockRandomSequences();var data=owner.values();var loot=base.withSequences(owner::values);
                    if(last!=null)state(data,last);
                    for(int n=0;n<16;n++){
                        last=rows.get(pos);int i=half*16+n;
                        int count=run(level,root.resolve("case-"+i),loot,base,data,sounds,rows,pos,old);
                        pos+=count+1;drops+=count;
                    }
                    refuses(level,root.resolve("baby-"+half),loot,data,-200,false);
                    refuses(level,root.resolve("shorn-"+half),loot,data,0,true);
                    owner.checkpoint();check(!data.dirty(),"sequence checkpoint dirty");check(Files.exists(world.resolve("data/minecraft/random_sequences.dat")),"missing physical sequence state");
                }
            }
            try(var save=SavedWorldStart.open(world)){state(save.prepareStockRandomSequences().values(),last);}
            eq(pos,rows.size());eq(drops,68);
            System.out.println("ResidentSheepShearingSequenceTest: 32 native named root draws, 16 wool colors, 68 exact final item bodies, 32 sound seeds, 32 physical entity reopens, 2 durable sequence checkpoints and reopens, 4 baby/sheared refusal controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
