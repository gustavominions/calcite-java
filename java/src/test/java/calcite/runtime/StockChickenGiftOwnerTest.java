package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual positive NoAI saved timer, existing native/legacy constructor paths,
 * authored table and deterministic zero-draw named saved-data owner. */
public final class StockChickenGiftOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(159,1);
    private static final Vec3 AT=new Vec3(8.5,64,8.5);
    private static final String TABLE=StockChickenLayLoot.SEQUENCE;
    private record Case(long base,int delay,String variant,String voice,boolean silent){}
    private static final List<Case> CASES=List.of(
            new Case(5,26,"temperate","classic",false),new Case(6,51,"warm","picky",false),
            new Case(5,1,"cold","classic",false),new Case(6,2,"temperate","picky",false),
            new Case(5,26,"warm","classic",true),new Case(6,51,"cold","picky",true));
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static String digest(Tag tag)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNetwork(tag)));}
    private static LongArrayTag named(SavedRandomSequences sequences){
        var map=((CompoundTag)sequences.packed().children().get("sequences")).children();
        return map.containsKey(TABLE)?(LongArrayTag)((CompoundTag)map.get(TABLE)).children().get("source"):null;
    }
    private static void words(SavedRandomSequences bank,String low,String high){
        var row=named(bank);check(row!=null,"named sequence absent");eq(row.get(0),Long.parseLong(low));eq(row.get(1),Long.parseLong(high));
    }
    private static List<String[]> nativeRows()throws IOException{
        try(var in=Objects.requireNonNull(StockChickenGiftOwnerTest.class.getResourceAsStream("stock-chicken-gift-native.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
    }
    private static void exactData(StockBlockLoot base,List<String[]> rows)throws Exception{
        eq(rows.size(),288);
        for(int p=0;p<rows.size();p+=4){
            var row=rows.get(p);long seed=Long.parseLong(row[0]);int salt=Integer.parseInt(row[1]);
            boolean w=Boolean.parseBoolean(row[2]),named=Boolean.parseBoolean(row[3]);int initial=Integer.parseInt(row[4]);
            var bank=SavedRandomSequences.load(seed,Optional.empty());bank.defaults(salt,w,named);
            if(initial==1)bank.checkpointed();
            if(initial==2){bank.withSequence(TABLE,r->r.nextFloat());bank.checkpointed();}
            var loot=base.withSequences(()->bank);
            check(loot.stockChickenGiftReady(),"authenticated stock gift required");
            eq(loot.stockChickenGiftItem("nonstock:unknown"),null);
            for(int i=0;i<3;i++){
                var r=rows.get(p+i);
                eq(loot.stockChickenGift(r[5]),r[6]);eq(r[7],"1");words(bank,r[8],r[9]);
                eq(bank.dirty(),Boolean.parseBoolean(r[10]));eq(digest(bank.packed()),r[11]);
            }
            var cold=SavedRandomSequences.load(seed,Optional.of(bank.packed()));var r=rows.get(p+3);
            eq(base.withSequences(()->cold).stockChickenGift("minecraft:temperate"),"minecraft:egg");
            words(cold,r[6],r[7]);eq(cold.dirty(),false);eq(digest(cold.packed()),r[8]);
        }
        eq(StockChickenLayLoot.verified(Map.of()),false);
        eq(StockChickenLayLoot.verified(Map.of(StockChickenLayLoot.PATH,Map.of("random_sequence","changed:loot"))),false);
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag row(Case c){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:chicken"));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(AT));f.put("Motion",vec(new Vec3(0,0,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("variant",new StringTag("minecraft:"+c.variant()));
        f.put("sound_variant",new StringTag("minecraft:"+c.voice()));f.put("EggLayTime",new IntTag(c.delay()));
        if(c.silent())f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemPhysics physics(TicketedStockLevel level)throws IOException{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain");});
        var fluid=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
            public void event(BlockPos p,int id,int data){throw new AssertionError("fluid");}
            public void sound(BlockPos p,String s){throw new AssertionError("sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("edit");}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluid));return physics;
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,Case c,StockBlockLoot loot,
                                        boolean production,List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var ids=new StockEntityIds();var uuids=new AtomicInteger(1);
        var o=new LiveItemEntities(physics(level),disk,ids,()->new UUID(55,uuids.getAndIncrement()));
        var seeds=new RegionCounters.Seeds(c.base()*198719L+38801L,0);
        if(production)o.bindNativeSavedConstructorReservations(new StockConstructorReservations(seeds,0));
        else o.bindBodySeeds(seeds,()->0L);
        if(loot!=null)o.bindStockChickenGiftLoot(loot);
        o.bindResidentIdleAmbient(sounds::add);
        o.activate(COL);eq(o.mobViews().size(),1);return o;
    }
    private static CompoundTag saved(ItemEntityAnvil disk,UUID id)throws Exception{
        return disk.read(COL).entities().stream().filter(r->id.equals(EntityUuids.read(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void explicit(TicketedStockLevel level,Path root,StockBlockLoot base,List<String> nativeAmbient)throws Exception{
        for(int index=0;index<CASES.size();index++){
            var c=CASES.get(index);var disk=new ItemEntityAnvil(root.resolve("explicit-"+index));
            disk.initializeIfAbsent(COL,List.of(row(c)),0,()->{});
            var bank=SavedRandomSequences.load(42,Optional.empty());var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            var o=open(level,disk,c,base.withSequences(()->bank),false,sounds);
            for(int tick=1;tick<=c.delay();tick++){
                o.tick(List.of(COL),Map.of(COL,1L),tick,2);
                var f=nativeAmbient.get(index*240+tick-1).split("\\|",-1);
                eq(o.bodyRandomState(BODY).orElseThrow().seed(),Long.parseLong(f[2]));
                if(tick<c.delay()){eq(named(bank),null);eq(o.views().size(),0);}
                else{
                    eq(o.views().size(),1);check(named(bank)!=null,"seeded due gift missed named source");
                    var egg=o.views().getFirst();var d=f[6].split(",");
                    eq(egg.uuid(),new UUID(Long.parseLong(d[0]),Long.parseLong(d[1])));
                    eq(Integer.toUnsignedString(Float.floatToRawIntBits(egg.yaw())),d[2]);
                    eq(Long.toUnsignedString(Double.doubleToRawLongBits(egg.velocity().x())),d[3]);
                    eq(Long.toUnsignedString(Double.doubleToRawLongBits(egg.velocity().y())),d[4]);
                    eq(Long.toUnsignedString(Double.doubleToRawLongBits(egg.velocity().z())),d[5]);
                    eq(o.bodyRandomState(egg.uuid()).orElseThrow().seed(),Long.parseLong(d[6]));
                    eq(StockItemData.name(egg.stack().item()),StockChickenLayLoot.item("minecraft:"+c.variant()));
                    o.flush(tick,()->{});eq(saved(disk,BODY).children().get("EggLayTime"),new IntTag(Integer.parseInt(f[3])));
                    eq(saved(disk,egg.uuid()).children().get("PickupDelay"),new ShortTag((short)10));
                    var cold=open(level,new ItemEntityAnvil(root.resolve("explicit-"+index)),c,null,false,new ArrayList<>());
                    eq(cold.views().getFirst().stack(),egg.stack());eq(cold.views().getFirst().velocity(),egg.velocity());
                }
            }
        }
    }
    private record Result(List<CompoundTag> rows,List<ResidentIdleAmbient.Sound> sounds,boolean eggSound,LongArrayTag source){}
    private static Result production(TicketedStockLevel level,Path root,StockBlockLoot base,Case c,boolean bind,boolean clean)throws Exception{
        Files.createDirectories(root);var worldDir=Files.createDirectory(root.resolve("world"));
        SavedWorldStartTest.setUp(worldDir);
        var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(row(c)),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();Result result;
        Path file=worldDir.resolve("data/minecraft/random_sequences.dat");
        try(var world=SavedWorldStart.open(worldDir)){
            var saver=world.prepareStockRandomSequences();var bank=saver.values();
            if(clean)saver.checkpoint();
            byte[] before=Files.exists(file)?Files.readAllBytes(file):null;
            var o=open(level,disk,c,bind?base.withSequences(saver::values):null,true,sounds);
            check(o.savedResidentAmbientRandomState(BODY).isPresent(),"existing production reserved saved body");
            for(int tick=1;tick<=c.delay();tick++){
                o.tick(List.of(COL),Map.of(COL,1L),tick,2);
                if(tick<c.delay()){
                    check(o.savedResidentAmbientRandomState(BODY).isPresent(),"existing private ambient before due");
                    eq(named(bank),null);eq(o.views().size(),0);
                }
            }
            // The older production ambient due refusal is unchanged.
            eq(o.savedResidentAmbientRandomState(BODY).isPresent(),false);
            eq(o.views().size(),1);
            var item=o.views().getFirst();eq(StockItemData.name(item.stack().item()),StockChickenLayLoot.item("minecraft:"+c.variant()));
            eq(named(bank)!=null,bind);eq(bank.dirty(),!clean);
            o.flush(c.delay(),()->{});var rows=new ItemEntityAnvil(root.resolve("entities")).read(COL).entities();
            eq(rows.size(),2);eq(saved(disk,item.uuid()).children().get("PickupDelay"),new ShortTag((short)10));
            result=new Result(rows,List.copyOf(sounds),o.mobViews().getFirst().eggSound()!=null,named(bank));
            saver.checkpoint();eq(bank.dirty(),false);
            if(clean){
                // Native made_sequence alone does not dirty a clean bank.
                eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                if(bind){bank.draw("minecraft:test_fixture",7);saver.checkpoint();}
            }
        }
        try(var world=SavedWorldStart.open(worldDir)){
            var bank=world.prepareStockRandomSequences().values();eq(named(bank),result.source());
        }
        var cold=new ItemEntityAnvil(root.resolve("entities"));eq(cold.read(COL).entities(),result.rows());
        return result;
    }
    public static void main(String[] args)throws Exception{
        var jar=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SERVER_JAR")));
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var base=StockBlockLoot.load(jar,registry);var nativeRows=nativeRows();exactData(base,nativeRows);
        List<String> ambient;
        try(var in=Objects.requireNonNull(StockChickenGiftOwnerTest.class.getResourceAsStream("resident-egg-ambient-0a957126.tsv"))){
            ambient=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-chicken-gift");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            explicit(level,root,base,ambient);
            for(int i=0;i<3;i++){
                var c=CASES.get(i);boolean clean=i==1;
                var a=production(level,root.resolve("legacy-"+i),base,c,false,clean);
                var b=production(level,root.resolve("named-"+i),base,c,true,clean);
                eq(b.rows(),a.rows());eq(b.sounds(),a.sounds());eq(b.eggSound(),a.eggSound());
                var expected=nativeRows.stream().filter(r->r[0].equals("42")&&r[1].equals("0")&&r[2].equals("true")
                        &&r[3].equals("true")&&r[4].equals(clean?"1":"0")&&r[5].equals("minecraft:"+c.variant())).findFirst().orElseThrow();
                eq(b.source().get(0),Long.parseLong(expected[8]));eq(b.source().get(1),Long.parseLong(expected[9]));
            }
            System.out.println("216 actual authored native gifts +72 cold zero-draw sequence states; 6 seeded exact egg/cold routes; 3 actual production reservation routes preserve legacy body/item/sounds, fresh/clean physical sequence saves");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
