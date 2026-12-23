package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** The CAL-2783 colour comparisons through the live lock and compiled match_tool consumers. */
public final class LiveItemPredicateColorTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos CHEST=new BlockPos(4,64,3);
    private static int item(String name){return StockItemData.id("minecraft:"+name);}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static CompoundTag c(Map<String,Tag> map){return new CompoundTag(map);}
    private static CompoundTag text(String message,String color){return c(Map.of("text",new StringTag(message),"color",new StringTag(color)));}
    private static CompoundTag color(String color){return c(Map.of("color",new StringTag(color)));}
    private static Stack stick(String color){return new Stack(item("stick"),1,List.of(new Change(Component.CUSTOM_NAME,new StockItemLabel(text("x",color)))));}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static StockItemLock exact(String key,Tag value){
        return Objects.requireNonNull(StockItemLock.fromFields(Map.of("components",c(Map.of("minecraft:"+key,value)))));
    }
    private static StockItemLock partial(String key,Tag value){
        return Objects.requireNonNull(StockItemLock.fromFields(Map.of("predicates",c(Map.of("minecraft:"+key,value)))));
    }
    private static Tag contains(String key,Tag... values){
        return c(Map.of(key,c(Map.of("contains",new ListTag(values.length==0?0:values[0].type(),List.of(values))))));
    }
    private static Stack book(String color){
        var data=new StockBookCodec.StyledBook(new BookText("T",null),"A",0,
                List.of(new StockBookCodec.Page(new StringTag("one"),null),new StockBookCodec.Page(text("two",color),null)),true);
        return new Stack(item("written_book"),1,List.of(new Change(Component.WRITTEN_BOOK,data)));
    }
    private static void cases(){
        Stack written=book("red"),hexed=book("#FF5555");
        Stack named=new Stack(item("stick"),1,List.of(new Change(Component.CUSTOM_NAME,new StockItemLabel(text("x","red"))),
                new Change(Component.CUSTOM_DATA,new StockItemMetadata(color("red")))));
        Stack namedHex=new Stack(item("stick"),1,List.of(new Change(Component.CUSTOM_NAME,new StockItemLabel(text("x","#ff5555"))),
                new Change(Component.LORE,new StockItemLabel.Lore(List.of(new StockItemLabel(text("y","#55FF55")))))));
        Stack namedBox=new Stack(item("shulker_box"),1,List.of(new Change(Component.CONTAINER,
                new ContainerValue(1,Map.of(0,stick("red"))))));
        // All thirteen new upstream rows from src/test/item_predicates.calx.
        check(partial("written_book_content",contains("pages",text("two","#FF5555"))).matches(written),"red book equals hex");
        check(!partial("written_book_content",contains("pages",text("two","#FF5554"))).matches(written),"near colour not equal");
        check(partial("written_book_content",contains("pages",text("two","red"))).matches(hexed),"hex book equals red");
        check(!partial("written_book_content",contains("pages",text("two","dark_red"))).matches(hexed),"dark red not equal");
        check(exact("custom_name",text("x","#FF5555")).matches(named),"named stick equals hex");
        check(!exact("custom_name",text("x","#FF5556")).matches(named),"named stick one RGB channel different");
        check(!exact("custom_data",color("#FF5555")).matches(named),"raw custom data remains distinct");
        check(exact("custom_data",color("red")).matches(named),"raw data exact");
        check(exact("custom_name",text("x","red")).matches(namedHex),"hex stick equals named");
        check(exact("lore",new ListTag(10,List.of(text("y","green")))).matches(namedHex),"hex lore equals green");
        check(!exact("lore",new ListTag(10,List.of(text("y","dark_green")))).matches(namedHex),"hex lore not dark green");
        check(partial("container",contains("items",c(Map.of("components",c(Map.of("minecraft:custom_name",text("x","#FF5555"))))))).matches(namedBox),
                "nested item component colour");
        check(!partial("container",contains("items",c(Map.of("components",c(Map.of("minecraft:custom_name",text("x","#FF5550"))))))).matches(namedBox),
                "nested item different RGB");
        check(!partial("container",contains("items",c(Map.of("unknown",new StringTag("ignored"))))).matches(namedBox),"unknown nested predicate fails closed");
        check(!partial("written_book_content",c(Map.of("pages",c(Map.of("contains",new StringTag("bad")))))).matches(written),"malformed page predicate fails closed");
        var unknown=c(Map.of("unknown",new StringTag("unsupported")));
        var countZero=c(Map.of("test",unknown,"count",new IntTag(0)));
        check(!partial("container",c(Map.of("items",c(Map.of("count",new ListTag(10,List.of(countZero))))))).matches(namedBox),
                "unsupported nested test cannot succeed as a zero count");
        check(!partial("container",c(Map.of("items",c(Map.of("size",unknown))))).matches(namedBox),"unknown size bound cannot grant a match");

        // Native raw-value rules also apply inside a container's nested component patch.
        Tag x=c(Map.of("components",c(Map.of("minecraft:custom_name",text("x","red"),"minecraft:custom_data",color("red")))));
        Tag y=c(Map.of("components",c(Map.of("minecraft:custom_name",text("x","#FF5555"),"minecraft:custom_data",color("red")))));
        Tag z=c(Map.of("components",c(Map.of("minecraft:custom_name",text("x","#FF5555"),"minecraft:custom_data",color("#FF5555")))));
        check(StockComponentEquality.texts(x,y)&&!StockComponentEquality.texts(x,z),"only text colours are semantic");
        for(String key:List.of("custom_data","entity_data","bucket_entity_data","block_entity_data"))
            check(!StockComponentEquality.component(key,color("red"),color("#FF5555")),"raw "+key);
        check(!StockComponentEquality.raw(new FloatTag(Float.intBitsToFloat(0x7fc00001)),new FloatTag(Float.intBitsToFloat(0x7fc00002))),
                "native float bit comparison");
        check(StockComponentEquality.raw(new IntArrayTag(new int[]{1,2}),new IntArrayTag(new int[]{1,2})),"array value equality");
    }
    private static void loot()throws Exception{
        // An isolated table fixture invokes the real compiler without altering the verified production bundle.
        var docs=Map.of("blocks/stone",calcite.data.JsonReader.parseTree("""
                {"type":"minecraft:block","pools":[{"rolls":1,"entries":[{"type":"minecraft:item","name":"minecraft:diamond",
                "conditions":[{"condition":"minecraft:match_tool","predicate":{"components":{"minecraft:custom_name":{"text":"x","color":"#FF5555"}}}}]}]}]}
                """));
        var ctor=StockBlockLoot.class.getDeclaredConstructor(Map.class,Map.class,Map.class,Map.class,Map.class);
        ctor.setAccessible(true);
        var loot=ctor.newInstance(docs,Map.of(),Map.of(),Map.of(),Map.of());
        check(loot.supports(state("stone")),"real loot compiler admits exact text predicate");
        var wanted=List.of(new Stack(item("diamond"),1,List.of()));
        check(loot.drops(state("stone"),stick("red"),new Random(2)).equals(wanted),"match_tool accepts named");
        check(loot.drops(state("stone"),stick("#ff5555"),new Random(2)).equals(wanted),"match_tool accepts hex");
        check(loot.drops(state("stone"),stick("#FF5556"),new Random(2)).isEmpty(),"match_tool denies different RGB");
        var raw=Map.of("blocks/stone",calcite.data.JsonReader.parseTree("""
                {"type":"minecraft:block","pools":[{"rolls":1,"entries":[{"type":"minecraft:item","name":"minecraft:diamond",
                "conditions":[{"condition":"minecraft:match_tool","predicate":{"components":{"minecraft:custom_data":{"color":"#FF5555"}}}}]}]}]}
                """));
        var rawLoot=ctor.newInstance(raw,Map.of(),Map.of(),Map.of(),Map.of());
        for(String color:List.of("#FF5555","red")){
            Stack tool=new Stack(item("stick"),1,List.of(new Change(Component.CUSTOM_DATA,new StockItemMetadata(color(color)))));
            check(rawLoot.drops(state("stone"),tool,new Random(2)).equals(color.equals("red")?List.of():wanted),"raw match_tool "+color);
        }
    }
    private static AuthoritativeMovement.Snapshot motion(){
        var pos=new Vec3(3.5,64,1.5);var zero=new Vec3(0,0,0);
        var phys=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(phys,new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,
                pos,pos,zero,0,0,0,false,0,true,false);
    }
    private static void storage()throws Exception{
        var names=new SavedChunkTicks.Names(){
            public int id(String name){throw new AssertionError();}
            public String name(int id){throw new AssertionError();}
        };
        var owner=new StockPlayInventoryOwner(null,0,()->true);
        var saved=new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),"x",new IntTag(CHEST.x()),"y",new IntTag(CHEST.y()),
                "z",new IntTag(CHEST.z()),"lock",exact("custom_name",text("x","#FF5555")).saved(),"Items",new ListTag(0,List.of())));
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos pos){
                var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var doc=ChunkNbtDocument.createFull(pos,0);
                if(pos.equals(CENTER)){
                    int chest=state("chest");column.setBlock(CHEST.x(),CHEST.y(),CHEST.z(),chest);
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    palette.set(CHEST.x(),CHEST.y()&15,CHEST.z(),chest);
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette));
                    var data=new LinkedHashMap<>(doc.tag().children());data.put("block_entities",new ListTag(10,List.of(saved)));
                    doc=doc.withTag(c(data));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(c(f));
                return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                        ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        };
        try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("no generation");},
                new Immediate(),false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.enter(1,motion());level.settleBetweenTicks();level.startWork(CENTER,true);level.startWork(CENTER,false);
            var world=new LivePlayWorld(level,false,e->{});
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,n->R.blockType(R.blockStates().decode(new StringTag(n))),fluids,32);
            var ingress=new LiveBlockUseIngress(world,blocks,owner,LiveItemPredicateColorTest::motion,()->false,0,256,
                    p->true,p->false,b->true,hand->{},null,false,shapes,new UUID(0,4));
            for(String color:List.of("#FF5556","red","#ff5555")){
                Stack held=stick(color);owner.inventory().setMenuSlot(36,held);
                var out=new ArrayList<byte[]>();
                ingress.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,CHEST.pack(),1,.5F,1F,.5F,false,false,1)),
                        out::add,CENTER::equals);
                boolean allowed=!color.equals("#FF5556");check(owner.tableOpen()==allowed,"real saved lock colour "+color);
                if(allowed){
                    int menu=out.stream().map(b->{try{return PlayContainerPackets.readOpenScreen(b).container();}catch(Exception other){return -1;}})
                            .filter(n->n>=0).findFirst().orElseThrow();
                    owner.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(menu),ignored->{});
                }
                check(held.equals(owner.held())&&world.blockEntity(CHEST).orElseThrow().equals(saved),"key and saved lock unchanged");
            }
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    public static void main(String[] args)throws Exception{
        cases();loot();storage();
        System.out.println("CAL-2783: all 13 new native predicate rows, raw NBT exceptions, compiled match_tool and real locked chest use/close packets");
    }
}
