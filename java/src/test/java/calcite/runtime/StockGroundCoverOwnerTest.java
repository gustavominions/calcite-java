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
public final class StockGroundCoverOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),CAVE=state("cave_air"),VOID=state("void_air"),STONE=state("stone"),
            FENCE=state("oak_fence"),LEAVES=state("oak_leaves","persistent","true"),BOTTOM=state("stone_slab","type","bottom"),
            WATER=state("water","level","0"),HONEY=state("honey_block"),MAGMA=state("magma_block"),MOSS=state("moss_block");
    private static final List<String> CARPETS=List.of("white_carpet","orange_carpet","magenta_carpet","light_blue_carpet",
            "yellow_carpet","lime_carpet","pink_carpet","gray_carpet","light_gray_carpet","cyan_carpet",
            "purple_carpet","blue_carpet","brown_carpet","green_carpet","red_carpet","black_carpet","moss_carpet");
    private record Row(BlockPos p,int plant,int soil,boolean valid,int dropCount){}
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
        var out=new ArrayList<Row>();
        int[] carpet={STONE,FENCE,LEAVES,BOTTOM,WATER,HONEY,MAGMA,MOSS,AIR,CAVE,VOID};
        for(int i=0;i<CARPETS.size();i++){
            int soil=carpet[i%carpet.length];
            out.add(new Row(at(i),state(CARPETS.get(i)),soil,!ChunkProperties.vanilla26_4_1().air(soil),i==2?0:1));
        }
        int i=0;int[] litter={STONE,HONEY,MAGMA,MOSS,FENCE,LEAVES,BOTTOM,WATER};
        for(String facing:List.of("north","east","south","west"))for(int amount=1;amount<=4;amount++,i++){
            int soil=litter[i%litter.length];
            out.add(new Row(at(i+CARPETS.size()),state("leaf_litter","facing",facing,"segment_amount",""+amount),
                    soil,i%litter.length<4,i==0||i==15?0:amount));
        }
        return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private static void matrix(StockFluidFacts facts)throws Exception{
        int[] soils={AIR,CAVE,VOID,STONE,FENCE,LEAVES,BOTTOM,WATER,HONEY,MAGMA,MOSS};
        int[] plants={state("moss_carpet"),state("leaf_litter")};
        check(!facts.sturdy(FENCE,1)&&facts.centerSupport(FENCE,1)&&!facts.sturdy(LEAVES,1)&&facts.collisionFace(LEAVES,1)
                &&facts.sturdy(HONEY,1)&&!facts.collisionFace(HONEY,1),"native static geometry contrasts");
        var table=new StringBuilder();
        for(int s=20;s<=21;s++)for(int direction=0;direction<6;direction++)for(int b=0;b<soils.length;b++){
            int soil=soils[b];
            int support=LiveGroundCover.support(plants[s-20],ChunkProperties.vanilla26_4_1().air(soil),()->facts.sturdy(soil,1)?1:0);
            table.append(s).append('|').append(direction).append('|').append(b).append('|').append(support==0?0:s).append('\n');
        }
        check(digest(table.toString()).equals("7472c76dcac91dcb42ddaa4fec587994524a06f0a48155f235099802a44539e3"),"native ground cover matrix");
        var owners=new TreeSet<String>();int states=0;
        for(int s=0;s<R.blockStates().size();s++)if(LiveGroundCover.handles(s)){states++;owners.add(R.blockName(R.blockType(s)));}
        check(states==33&&owners.size()==18&&digest(String.join("\n",owners)+"\n")
                .equals("9d2c95e2971b56ba766832edf764a6a1af9737969676a30a90fb71360235946e"),"native exact owner class set");
        check(LiveGroundCover.support(plants[0],false,()->{throw new AssertionError("carpet never queries sturdy");})==1,"native nonair-only carpet");
        check(LiveGroundCover.support(plants[1],false,()->-1)==-1,"unknown litter geometry not refused");
        System.out.println("stock ground cover: 132 exact native support rows, 18 native owner classes, 33 registered states");
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var row:ROWS){
            var p=row.p;palette.set(p.x()&15,p.y()&15,p.z()&15,row.plant);
            palette.set(p.x()&15,(p.y()-1)&15,p.z()&15,row.soil);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-ground-cover");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held ground cover chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();int valid=0,total=0,stacks=0;
                        for(var row:ROWS){
                            var p=row.p;expected(world,p,row.plant);expected(world,down(p),row.soil);
                            owner.stockGameRules().set("block_drops",row.dropCount>0?1:0);
                            pubs.drain();published.clear();var side=p.offset(0,1,0);put(world,side,STONE);
                            if(row.valid){
                                valid++;expected(world,p,row.plant);
                                check(published.equals(List.of(new Edit(side,3)))&&events(pubs.drain(),p,row.plant)==0,"valid ground cover upward shape retention "+p+" "+published);
                                published.clear();put(world,down(p),AIR);
                                check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3))),"native ground cover loss order "+published);
                            }else check(published.equals(List.of(new Edit(side,3),new Edit(p,3))),"invalid native cover support "+published);
                            expected(world,p,AIR);check(events(pubs.drain(),p,row.plant)==1,"native exact ground cover break");
                            if(row.dropCount>0){
                                stacks++;total+=row.dropCount;
                                int wanted=StockItemData.id(R.blockName(R.blockType(row.plant)));
                                check(items.views().stream().anyMatch(v->v.stack().item()==wanted&&v.stack().count()==row.dropCount),"native item and segment count");
                            }
                            check(items.views().size()==stacks&&items.views().stream().mapToInt(v->v.stack().count()).sum()==total,"native count/suppression");
                        }
                        check(valid==22&&total==51&&stacks==30,"ground cover totals "+valid+"/"+total+"/"+stacks);
                        int litter=StockItemData.id("minecraft:leaf_litter");
                        check(items.views().stream().filter(v->v.stack().item()==litter).mapToInt(v->v.stack().count()).sum()==35,"leaf litter actual 35 items");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold ground cover removal "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==30,"physical 30 stock item stacks");
            System.out.println("stock ground cover: 33 physical states, 22 valid retentions, 33 ordered natural breaks/events, 30 stacks/51 items incl 35 leaf litter, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
