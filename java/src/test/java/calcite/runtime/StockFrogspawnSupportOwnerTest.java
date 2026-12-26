package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual stock ordinary carpet and leaf litter shape support and count-based loot. */
public final class StockFrogspawnSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),FROG=state("frogspawn");
    private static int[] soils(){return new int[]{AIR,state("water","level","0"),state("water","level","5"),
        state("oak_slab","type","bottom","waterlogged","true"),state("lava","level","0"),STONE,state("ice")};}
    private record Row(BlockPos p,int plant,int soil,boolean valid,int dropCount){}
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+2+4*(i%4),68,COLUMN.z()*16+3+5*(i/4));}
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
        var out=new ArrayList<Row>();int[] soils=soils();for(int i=0;i<soils.length;i++)out.add(new Row(at(i),FROG,soils[i],i>=1&&i<=3,0));return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private static void matrix(StockFluidFacts facts)throws Exception{
        int[] soils=soils();var table=new StringBuilder();
        for(int s=20;s<=22;s++)for(int direction=0;direction<6;direction++)for(int b=0;b<soils.length;b++){
            int soil=soils[b];boolean valid=LiveFrogspawnSupport.survives(facts.fluid(soil)==1,s==20);
            table.append(s).append('|').append(direction).append('|').append(b).append('|').append(valid?s:0).append('\n');
        }
        check(digest(table.toString()).equals("a71ce095627ea5b5bd8689549c03da7892de9c479c752809c9bfcffd107099a6"),"native frogspawn matrix");
        int count=0;for(int state=0;state<R.blockStates().size();state++)if(LiveFrogspawnSupport.handles(state))count++;
        check(count==1&&facts.fluid(FROG)==0,"one dry stock frogspawn state");
        System.out.println("stock frogspawn support: 126 exact native rows and one state");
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
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-frogspawn-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held frogspawn support chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();int valid=0,total=0,stacks=0;
                        for(var row:ROWS){
                            var p=row.p;expected(world,p,row.plant);expected(world,down(p),row.soil);
                            owner.stockGameRules().set("block_drops",1);
                            pubs.drain();published.clear();var side=p.offset(0,1,0);put(world,side,STONE);
                            if(row.valid){
                                valid++;expected(world,p,row.plant);
                                check(published.equals(List.of(new Edit(side,3)))&&events(pubs.drain(),p,row.plant)==0,"valid frogspawn support upward shape retention "+p+" "+published);
                                published.clear();put(world,down(p),AIR);
                                check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3))),"native frogspawn support loss order "+published);
                            }else check(published.equals(List.of(new Edit(side,3),new Edit(p,3))),"invalid native cover support "+published);
                            expected(world,p,AIR);check(events(pubs.drain(),p,row.plant)==1,"native exact frogspawn support break");
                            if(row.dropCount>0){
                                stacks++;total+=row.dropCount;
                                int wanted=StockItemData.id(R.blockName(R.blockType(row.plant)));
                                check(items.views().stream().anyMatch(v->v.stack().item()==wanted&&v.stack().count()==row.dropCount),"native item and segment count");
                            }
                            check(items.views().size()==stacks&&items.views().stream().mapToInt(v->v.stack().count()).sum()==total,"native count/suppression");
                        }
                        check(valid==3&&total==0&&stacks==0,"frogspawn support totals "+valid+"/"+total+"/"+stacks);
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold frogspawn support removal "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"native no-entity loot suppressed");
            System.out.println("stock frogspawn support: 7 physical states, 3 valid water/flowing/waterlogged retentions, 7 ordered natural breaks/events, no loot, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
