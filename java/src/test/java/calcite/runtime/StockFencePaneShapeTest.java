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

/** Native fence pane shape shape updates in actual saved stock chunks. */
public final class StockFencePaneShapeTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),BARRIER=state("barrier"),PUMPKIN=state("pumpkin"),SHULKER=state("shulker_box"),OAK=state("oak_fence"),NETHER=state("nether_brick_fence"),PANE=state("iron_bars"),WALL=state("cobblestone_wall");
    private static final List<String> FENCES=List.of("oak_fence","spruce_fence","birch_fence","jungle_fence","acacia_fence","dark_oak_fence","mangrove_fence","cherry_fence","pale_oak_fence","bamboo_fence","crimson_fence","warped_fence","poplar_fence","nether_brick_fence");
    private static List<String> panes(){var out=new ArrayList<String>();for(String c:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"))out.add(c+"_stained_glass_pane");out.addAll(List.of("glass_pane","iron_bars","copper_bars","exposed_copper_bars","weathered_copper_bars","oxidized_copper_bars","waxed_copper_bars","waxed_exposed_copper_bars","waxed_weathered_copper_bars","waxed_oxidized_copper_bars"));return out;}
    private record Row(BlockPos p,String name,Direction toward,boolean wet,int baseMask){}
    private static int shape(String name,int mask,boolean wet){var props=new String[10];for(int d=2;d<6;d++){props[(d-2)*2]=Direction.values()[d].name().toLowerCase(Locale.ROOT);props[(d-2)*2+1]=Boolean.toString((mask&(1<<(d-2)))!=0);}props[8]="waterlogged";props[9]=Boolean.toString(wet);return state(name,props);}
    private static List<Row> rows(){var out=new ArrayList<Row>();var names=new ArrayList<>(FENCES);names.addAll(panes());int n=0;for(String name:names){var toward=Direction.values()[2+n%4];int bit=1<<(toward.ordinal()-2);out.add(new Row(at(n),name,toward,n%2==1,15^bit));n++;}return out;}
    private static final List<Row> ROWS=rows();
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
        var table=new StringBuilder();int[] kinds={OAK,NETHER,PANE};int gateN=state("oak_fence_gate","facing","north"),gateE=state("oak_fence_gate","facing","east");
        for(int code=64;code<160;code++)for(var d:Direction.values())for(int b=0;b<14;b++){
            final int n=b;int state=kinds[(code-64)/32],next=code;boolean wet=code%32>=16;
            if(d.ordinal()>=2){boolean linked=code<128?(b==6||b==7)&&LiveFencePaneSupport.sameFence(state,b==6?OAK:NETHER)||b==8&&LiveFencePaneSupport.gateAcross(Direction.NORTH,d)||b==9&&LiveFencePaneSupport.gateAcross(Direction.EAST,d):b==10||b==11;
                int exception=b==2||b==3||b==4||b==5||b==13?1:0;int join=LiveFencePaneSupport.join(linked,exception,()->n>=1&&n<=5||n==13?1:0);int bit=1<<(d.ordinal()-2);next=join==1?code|bit:code&~bit;}
            table.append(code).append('|').append(d.ordinal()).append('|').append(b).append('|').append(next).append('|').append(wet?1:0).append('\n');
        }
        check(digest(table.toString()).equals("9ccebc02998c7dbae37457906270dbe7380a975350c83cde40cefee068d41530"),"native 8064 exact geometry rows");
        int count=0;var types=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LiveFencePaneSupport.handles(s)){count++;types.add(R.blockName(R.blockType(s)));}
        check(count==1280&&types.size()==40,"actual 40 types and 1280 fence/pane states");
        check(facts.connectionException(LEAVES)&&facts.connectionException(SHULKER)&&facts.connectionException(BARRIER)&&facts.connectionException(PUMPKIN)&&!facts.connectionException(STONE)&&facts.wallJoin(WALL),"stock exact connection exceptions / wall tag");
        System.out.println("stock fence pane: 8064 exact native rows, forty owners, 1280 states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS)map.put(row.p,shape(row.name,row.baseMask,row.wet));return map;}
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
        var temp=Files.createTempDirectory("stock-fence pane shape-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("fence pane shape chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0;
                    for(var row:ROWS){var p=row.p;int old=shape(row.name,row.baseMask,row.wet),joined=shape(row.name,15,row.wet);expected(world,p,old);
                        var side=row.toward.move(p);published.clear();pubs.drain();put(world,up(p),STONE);expected(world,p,old);check(published.stream().noneMatch(e->e.p.equals(p)),"vertical shape unchanged");
                        published.clear();put(world,side,STONE);expected(world,p,joined);check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"native stone join one side");
                        published.clear();put(world,side,count%2==0?BARRIER:PUMPKIN);expected(world,p,old);check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"native exception disconnect");
                        int match=FENCES.contains(row.name)?row.name.equals("nether_brick_fence")?NETHER:OAK:count%2==0?PANE:WALL;
                        published.clear();put(world,side,match);expected(world,p,joined);check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"native same fence/pane or wall tag connect");
                        int mismatch=FENCES.contains(row.name)?row.name.equals("nether_brick_fence")?OAK:NETHER:OAK;
                        published.clear();put(world,side,mismatch);expected(world,p,old);check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"different family does not connect");
                        if(FENCES.contains(row.name)){
                            var across=row.toward.ordinal()/2==1?Direction.EAST:Direction.NORTH;
                            published.clear();put(world,side,state("oak_fence_gate","facing",across.name().toLowerCase(Locale.ROOT)));expected(world,p,joined);
                            check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"native gate crosses");
                            published.clear();put(world,side,state("oak_fence_gate","facing",row.toward.name().toLowerCase(Locale.ROOT)));expected(world,p,old);
                            check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"native gate along direction disconnects");
                        }
                        count++;
                    }
                    check(count==40&&items.views().isEmpty(),"native all forty owners; no shape loot");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==shape(row.name,row.baseMask,row.wet),"cold exact notified-side state "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5,"saved native water tick "+p+" "+water);else check(water.isEmpty(),"dry no water tick");
                }

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"physical no shape loot");
            System.out.println("stock fence pane shape: forty real held variants, forty vertical retentions, 160 flags2 side changes + 28 gate changes, twenty saved water queues5, no loot, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
