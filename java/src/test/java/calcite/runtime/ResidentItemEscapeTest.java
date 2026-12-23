package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native Body.closest_space for actually held, seed-backed loose items. */
public final class ResidentItemEscapeTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final long BASE=0x116254be1f222L;
    private static final Vec3 V=new Vec3(.08,-.03,-.12);
    private static final int[][] STEPS={{0,0,-1},{0,0,1},{-1,0,0},{1,0,0},{0,1,0}};
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private record Case(Vec3 at,int direction,int openMask,boolean slab,boolean piston,boolean unknown){}
    private static final List<Case> CASES=List.of(
            new Case(new Vec3(3.5,5.375,3.5),0,31,false,false,false), // equal distances: N first
            new Case(new Vec3(7.5,5.375,3.8),1,2,false,false,false),
            new Case(new Vec3(11.2,5.375,3.5),2,4,false,false,false),
            new Case(new Vec3(3.8,5.375,7.5),3,8,false,false,false),
            new Case(new Vec3(7.5,5.7,7.5),4,16,false,false,false),
            new Case(new Vec3(11.5,5.375,7.5),4,0,false,false,false), // all five full: default UP
            new Case(new Vec3(3.5,5.375,11.2),0,17,true,false,false), // slab is not full
            new Case(new Vec3(7.7,5.375,11.2),3,9,false,true,false), // north is moving whole stone
            new Case(new Vec3(.45,5.375,7.5),0,31,false,false,true)); // unknown neighboring chunk
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static int id(String n){return R.blockStates().decode(new StringTag("minecraft:"+n));}
    private static BlockPos block(Vec3 p){return new BlockPos((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()));}
    private static BlockPos side(BlockPos p,int d){var s=STEPS[d];return p.offset(s[0],s[1],s[2]);}
    private static FreshStockLighting.Full terrain(){
        var reg=R.blockStates();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),0);
        var cells=new LinkedHashMap<BlockPos,Integer>();var entities=new ArrayList<Tag>();
        for(var c:CASES){var p=block(c.at);cells.put(p,id("stone"));
            for(int d=0;d<5;d++)if((c.openMask&(1<<d))==0)cells.put(side(p,d),id("stone"));
            if(c.slab)cells.put(side(p,0),id("oak_slab"));
            if(c.piston){var at=side(p,0);cells.put(at,id("moving_piston"));entities.add(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:piston"),"x",new IntTag(at.x()),"y",new IntTag(at.y()),"z",new IntTag(at.z()),
                    "blockState",new StringTag("minecraft:stone"),"progress",new FloatTag(1F),"facing",new IntTag(5),
                    "extending",new ByteTag((byte)1),"source",new ByteTag((byte)0))));}
        }
        var col=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());cells.forEach((p,s)->{palette.set(p.x(),p.y(),p.z(),s);col.setBlock(p.x(),p.y(),p.z(),s);});
        var doc=ChunkNbtDocument.createFull(COL,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(10,entities));
        return new FreshStockLighting.Full(ChunkPacket.fromWorld(COL,col,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
    }
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static UUID uuid(int i){return new UUID(111,i);}
    private static CompoundTag saved(int i,Case c)throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(uuid(i)),
                "Pos",vec(c.at),"Motion",vec(V),"fall_distance",new DoubleTag(2),"Age",new ShortTag((short)2),"PickupDelay",new ShortTag((short)3),
                "Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of()))));
    }
    private static void stock(Path path,LiveItemPhysics world)throws Exception{
        var store=new ItemEntityAnvil(path);var rows=new ArrayList<CompoundTag>();for(int i=0;i<CASES.size();i++)rows.add(saved(i+1,CASES.get(i)));
        store.initializeIfAbsent(COL,rows,0,()->{});var owner=new LiveItemEntities(world,store,new StockEntityIds(),()->{throw new AssertionError("native seed owner supplier");});
        owner.bindBodySeeds(new RegionCounters.Seeds(BASE,0),()->0L);owner.activate(COL);owner.tick(List.of(COL),1,2);
        owner.flush(1,()->{});var written=store.read(COL).entities();eq(written.size(),CASES.size());
        for(var view:owner.views()){
            int n=view.entity();var c=CASES.get(n-1);var witness=new Random(mix(BASE^n));witness.nextLong();witness.nextLong();witness.nextFloat();witness.nextFloat();
            if(!c.unknown){
                double vx=V.x()*.75,vy=(V.y()-.04)*.75,vz=V.z()*.75;float speed=witness.nextFloat()*.2F+.1F;
                var expected=switch(c.direction){case 0->new Vec3(vx,vy,-speed);case 1->new Vec3(vx,vy,speed);case 2->new Vec3(-speed,vy,vz);case 3->new Vec3(speed,vy,vz);default->new Vec3(vx,speed,vz);};
                eq(view.position(),new Vec3(c.at.x()+expected.x(),c.at.y()+expected.y(),c.at.z()+expected.z()));
                eq(view.velocity(),new Vec3(expected.x()*.98F,expected.y()*.98F,expected.z()*.98F));eq(view.onGround(),false);
                var save=written.stream().filter(row->uuid(n).equals(LiveItemEntities.uuid(row.children().get("UUID")))).findFirst().orElseThrow();
                eq(save.children().get("fall_distance"),new DoubleTag(2));eq(save.children().get("Age"),new ShortTag((short)3));eq(save.children().get("PickupDelay"),new ShortTag((short)2));
            }
            eq(Legacy.fromState(owner.bodyRandomState(uuid(n)).orElseThrow()).nextLong(),witness.nextLong());
        }
        System.out.println("eight held native escape cases (tie order, each side, all blocked, slab and moving whole) and one unheld no-draw guard; exact position, velocity, body RNG and saved age/delay/fall");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("item-escape");var full=terrain();var reads=new AtomicInteger();
        var store=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos c){reads.incrementAndGet();return COL.equals(c)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos c,FreshStockLighting.Generated body,AtomicBoolean permit){throw new AssertionError("generated terrain");}
        };
        var names=new SavedChunkTicks.Names(){public int id(String n){throw new AssertionError();}public String name(int n){throw new AssertionError();}};
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,store,c->{throw new AssertionError(c);},pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.PREGEN,33))));level.startWork(COL,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(COL,false);
            int count=reads.get();stock(root,new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,16,new LivePlayWorld(level,false,e->{}),false,true));eq(reads.get(),count);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
