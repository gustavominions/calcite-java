package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual stock ordinary carpet and leaf litter shape support and count-based loot. */
public final class StockCakeSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),WATER=state("water","level","0"),
            LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence"),HONEY=state("honey_block"),
            BOTTOM=state("stone_slab","type","bottom"),TOP=state("stone_slab","type","top");
    private static final List<String> CANDLES=List.of("candle","white_candle","orange_candle","magenta_candle","light_blue_candle","yellow_candle","lime_candle","pink_candle","gray_candle","light_gray_candle","cyan_candle","purple_candle","blue_candle","brown_candle","green_candle","red_candle","black_candle");
    private record Row(BlockPos p,int plant,int soil,String loot){}
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+1+2*(i%7),68,COLUMN.z()*16+1+2*(i/7));}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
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
    private static List<Row> rows(){
        int[] soil={STONE,LEAVES,FENCE,HONEY,BOTTOM,TOP,AIR,WATER};var out=new ArrayList<Row>();int n=0;
        for(int bite=0;bite<7;bite++,n++)out.add(new Row(at(n),state("cake","bites",""+bite),soil[n%8],null));
        for(String candle:CANDLES)for(boolean lit:List.of(false,true)){
            out.add(new Row(at(n),state(candle+"_cake","lit",Boolean.toString(lit)),soil[n%8],candle));n++;
        }
        return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private static void matrix(StockFluidFacts facts)throws Exception{
        var table=new StringBuilder();var all=new HashSet<Integer>();
        for(int s=20;s<=60;s++){
            all.add(ROWS.get(s-20).plant);
            for(var d:Direction.values())for(int b=0;b<8;b++){
                int solid=b>=1&&b<=4?1:0,result=LiveCakeSupport.invalid(d,()->solid)?0:s;
                table.append(s).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('\n');
            }
        }
        check(digest(table.toString()).equals("1aa8a202c8c5782f3c381d4b4b60b2a8b7f5c773801ad0fd7fc9774bd219d1ed"),"1968 native exact support rows");
        int count=0;for(int s=0;s<R.blockStates().size();s++)if(LiveCakeSupport.handles(s)){count++;check(all.contains(s),"exact cake variants");}
        check(count==41&&all.size()==41&&facts.solid(STONE)&&!facts.solid(AIR)&&!facts.solid(WATER),"native solid and registered states");
        check(!LiveCakeSupport.invalid(Direction.UP,()->{throw new AssertionError("offside reads support");}),"native no offside support read");
        check(!LiveCakeSupport.invalid(Direction.DOWN,()->-1),"unknown solid fact not a rejected support");
        System.out.println("stock cake support: 1968 native exact rows, 41 registered states");
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var row:ROWS){
            var p=row.p;palette.set(p.x()&15,p.y()&15,p.z()&15,row.plant);
            palette.set(p.x()&15,(p.y()-1)&15,p.z()&15,row.soil);
            palette.set(p.x()&15,(p.y()-2)&15,p.z()&15,STONE);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var facts=StockFluidFacts.open(assets.resolve("features.gz"));matrix(facts);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-cake-support");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));fixture(region);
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
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(COLUMN)){
                        long stop=System.nanoTime()+30_000_000_000L;
                        while(!level.available(COLUMN)){
                            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                            if(System.nanoTime()>stop)throw new AssertionError("held cake support chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();int count=0,stacks=0,solid=0;
                        owner.stockGameRules().set("block_drops",1);
                        for(var row:ROWS){
                            var p=row.p;expected(world,p,row.plant);expected(world,down(p),row.soil);
                            if(facts.solid(row.soil))solid++;
                            pubs.drain();published.clear();var side=p.offset(0,1,0);put(world,side,STONE);expected(world,p,row.plant);
                            check(published.equals(List.of(new Edit(side,3))),"off-side invalid or valid cake retains");
                            published.clear();pubs.drain();put(world,down(p),row.soil==AIR?WATER:AIR);expected(world,p,AIR);
                            check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1,"native cake support loss "+published);
                            count++;
                            if(row.loot!=null){stacks++;int item=StockItemData.id("minecraft:"+row.loot);check(items.views().stream().anyMatch(v->v.stack().item()==item&&v.stack().count()==1),"actual candle cake item "+row.loot);}
                            check(items.views().size()==stacks,"plain cake drops none, candle cake drop one");
                        }
                        check(count==41&&stacks==34&&solid==31,"all stock variants, 34 candles, both support classes");
                        for(var name:CANDLES){int item=StockItemData.id("minecraft:"+name);check(items.views().stream().filter(v->v.stack().item()==item).mapToInt(v->v.stack().count()).sum()==2,"one per candle lit state");}
                        System.out.println("stock cake physical initial solid supports: "+solid+"/41");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold cake support removal "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==34,"physical 34 candle items");
            System.out.println("stock cake support: 41 held states, 41 off-side retentions and flags3 breaks/events, 34 mapped candle drops, seven plain cakes drop none, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
