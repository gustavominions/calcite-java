package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native wall shape shape updates in actual saved stock chunks. */
public final class StockWallShapeOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),HONEY=state("honey_block"),PUMPKIN=state("pumpkin"),TOP=state("stone_slab","type","top"),TORCH=state("torch"),PANE=state("iron_bars"),GATE_N=state("oak_fence_gate","facing","north"),GATE_E=state("oak_fence_gate","facing","east"),WALL=state("cobblestone_wall");
    private record Row(BlockPos p,int type,boolean wet,int mode){}
    private static List<Row> rows(){var out=new ArrayList<Row>();int i=0;for(int type=0;type<R.blockTypeCount();type++){
        int state=state(R.blockName(type).replace("minecraft:",""));if(LiveWallShape.handles(state)){out.add(new Row(at(i),state,i%2==1,i%4));i++;}
    }return out;}
    private static final List<Row> ROWS=rows();
    private static int shape(Row row,int code){return LiveWallShape.state(row.type,code+(row.wet?162:0));}
    private static int old(Row row){return shape(row,10);}
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int n){return new BlockPos(COLUMN.x()*16+2+4*(n%4),68+4*(n/16),COLUMN.z()*16+2+4*((n/4)%4));}
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
    private static BlockPos north(BlockPos p){return p.offset(0,0,-1);}
    private static BlockPos east(BlockPos p){return p.offset(1,0,0);}
    private static BlockPos west(BlockPos p){return p.offset(-1,0,0);}
    private static BlockPos south(BlockPos p){return p.offset(0,0,1);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){
        int got=world.state(p).orElseThrow();check(got==s,"state "+p+": "+R.commandText(got)+" != "+R.commandText(s));
    }
    private static long events(List<LiveBlockPublications.Packet> packets,BlockPos pos,int old){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,old,false);
        return packets.stream().filter(p->Arrays.equals(p.body(),wanted)).count();
    }
    private static String digest(String s)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    private static void matrix(StockFluidFacts facts)throws Exception{
        var table=new StringBuilder();for(int code=0;code<324;code++)for(var d:Direction.values())for(int cover=0;cover<32;cover++)for(int above:new int[]{0,11,12})for(int j=0;j<2;j++){
            int state=LiveWallShape.state(WALL,code);int next=LiveWallShape.updated(state,d,cover,j==1,above==11,above==12);
            table.append(100+code).append('|').append(d.ordinal()).append('|').append(cover).append('|').append(above).append('|').append(j).append('|').append(100+LiveWallShape.code(next)).append('|').append(code>=162?1:0).append('\n');
        }
        check(digest(table.toString()).equals("7588c4da6094d42cbf7573ced512775d5385327131eef8c0cda4b5b32398c87e"),"373248 exact native wall rows");
        int count=0;var names=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LiveWallShape.handles(s)){count++;names.add(R.blockName(R.blockType(s)));}
        check(count==11988&&names.size()==37&&digest(String.join("\n",names)+"\n").equals("e0508e7b9ab890b7b81678108109a907751f43d369bbc17b2efc8654aeb1b775"),"exact 37 native walls");
        check(facts.wallCover(HONEY,0,0,0)==31&&facts.wallCover(STONE,0,0,0)==31&&facts.wallCover(TOP,0,0,0)==0&&facts.wallPostOverride(TORCH),"actual stock coverage and post tag");
        System.out.println("stock wall: 373248 exact native rows, 37 owners, 11988 states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS)map.put(row.p,old(row));return map;}
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        if(c.equals(COLUMN))for(var row:initial().entrySet()){
            var p=row.getKey();palette.set(p.x()&15,p.y()&15,p.z()&15,row.getValue());
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,c.regionX(),c.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-wall shape-support");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)fixture(region,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null){var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());published.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),worldRef[0].updateFlags()));}
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(WORLD);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COLUMN,new Ticket(Type.FORCED,31))));
                    level.settleBetweenTicks();
                    for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COLUMN.x())<=2&&Math.abs(p.z()-COLUMN.z())<=2).toList()){
                        long stop=System.nanoTime()+15_000_000_000L;
                        while(!level.available(p)){level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>stop)throw new AssertionError("wall shape chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0;
                    for(var row:ROWS){var p=row.p;expected(world,p,old(row));published.clear();pubs.drain();put(world,down(p),STONE);expected(world,p,old(row));
                        check(published.stream().noneMatch(e->e.p.equals(p)),"native DOWN ignores shape");
                        published.clear();put(world,up(p),STONE);expected(world,p,shape(row,20));
                        check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"cover tall straight no post");
                        published.clear();put(world,up(p),TOP);expected(world,p,old(row));
                        check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"top slab bottom empty returns low straight");
                        int modifier=switch(row.mode){case 0->HONEY;case 1->TORCH;case 2->LiveWallShape.state(WALL,81);default->AIR;};
                        published.clear();put(world,up(p),modifier);int before=row.mode==0?20:row.mode==1||row.mode==2?91:10;
                        expected(world,p,shape(row,before));if(row.mode!=3)check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"honey outline / post override / wall post");
                        published.clear();int join=switch(row.mode){case 0->STONE;case 1->PANE;case 2->GATE_N;default->WALL;};
                        put(world,east(p),join);int after=row.mode==0?107:94;expected(world,p,shape(row,after));
                        check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"new east connection raises post");
                        published.clear();put(world,east(p),row.mode==2?GATE_E:PUMPKIN);expected(world,p,shape(row,before));
                        check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"exception or gate axis clears side");count++;
                    }
                    check(count==37&&items.views().isEmpty(),"all wall materials, no loot");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){var p=row.p;int code=row.mode==0?20:row.mode==1||row.mode==2?91:10;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==shape(row,code),"cold exact wall shape "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5,"saved wet wall tick "+p+" "+water);else check(water.isEmpty(),"dry wall no queue");
                }

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"physical no shape loot");
            System.out.println("stock wall shape: 37 held materials, 37 DOWN retentions, full/partial/honey cover, post override, wall post, four join types and negative gate/exception, 18 saved water queues5, no loot, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
