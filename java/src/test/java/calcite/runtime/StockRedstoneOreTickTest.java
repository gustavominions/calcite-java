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
public final class StockRedstoneOreTickTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone");
    private static int[] ores(){return new int[]{state("redstone_ore","lit","false"),state("redstone_ore","lit","true"),state("deepslate_redstone_ore","lit","false"),state("deepslate_redstone_ore","lit","true")};}
    private static final class NoDraw implements java.util.random.RandomGenerator{
        public long nextLong(){throw new AssertionError("native redstone ore random tick must not draw RNG");}
    }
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
    private static void matrix()throws Exception{
        var ore=ores();var table=new StringBuilder();var names=new TreeSet<String>();int count=0;
        for(int i=0;i<ore.length;i++){
            int next=LiveRedstoneOreTick.unlit(ore[i]);int flags=next==ore[i]?0:3;
            table.append(i).append('|').append(i&~1).append('|').append(flags).append('|').append(flags==0?0:1).append('\n');
            check(next==ore[i&~1],"native exact state pair");
            check(LightStates.vanilla26_4_1().emission(ore[i])==(i%2==1?9:0),"native stock emission");
        }
        check(digest(table.toString()).equals("5271f34d23d462b7df4d18927d14e38e0ab2b2646d1b58ff556c80a1d6b59692"),"native redstone ore matrix");
        for(int state=0;state<R.blockStates().size();state++)if(LiveRedstoneOreTick.handles(state)){count++;names.add(R.blockName(R.blockType(state)));}
        check(count==4&&digest(String.join("\n",names)+"\n").equals("baf2e610f09f6203032f9dd0db725d0060eaec6335c76c51860c1e09a20e6f1f"),"four stock states/two native owners");
        System.out.println("stock redstone ore tick: four exact native rows, two class owners, four registered states");
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        int[] ore=ores();for(int i=0;i<4;i++){
            var p=at(i);palette.set(p.x()&15,p.y()&15,p.z()&15,ore[i&~1]);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix();
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-redstone-ore-tick");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held redstone ore tick chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var live=owner.liveHooks(WORLD).orElseThrow();var ore=ores();int edited=0;
                        for(int i=0;i<4;i++){
                            var p=at(i);expected(world,p,ore[i&~1]);
                            if((i&1)!=0){put(world,p,ore[i]);check(world.light(p,false)==9,"held lit ore emission");}
                            pubs.drain();published.clear();live.randomTick(p,new NoDraw());
                            expected(world,p,ore[i&~1]);check(world.light(p,false)==0,"extinguished block light");
                            if((i&1)!=0){edited++;check(published.equals(List.of(new Edit(p,3))),"one native flags3 extinguish "+published);}
                            else check(published.isEmpty(),"unlit no edit");
                            check(events(pubs.drain(),p,ore[i])==0,"no native destruction event");
                            published.clear();live.randomTick(p,new NoDraw());check(published.isEmpty(),"repeat unlit no edit");
                        }
                        check(edited==2&&owner.liveItems(WORLD).orElseThrow().views().isEmpty(),"no loot, two lit edits");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ore=ores();for(int i=0;i<4;i++){var p=at(i);check(palette.get(p.x()&15,p.y()&15,p.z()&15)==ore[i&~1],"cold unlit ore "+p);}

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"no loot");
            System.out.println("stock redstone ore tick: 4 held ore states, 2 ordered flags3 extinguishes, 8 no-draw callbacks, 9-to-0 real block light, no loot/events, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
