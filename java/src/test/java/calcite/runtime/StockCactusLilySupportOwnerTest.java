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

/** Exact special vegetation support predicates and actual saved stock natural removal. */
public final class StockCactusLilySupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),CACTUS=state("cactus"),
            FARMLAND=state("farmland"),FENCE=state("oak_fence"),LEAVES=state("oak_leaves","persistent","true"),
            ICE=state("ice"),BRITTLE=state("brittle_ice"),FROSTED=state("frosted_ice"),
            WATER=state("water","level","0"),FLOW=state("water","level","3"),
            WET=state("oak_trapdoor","waterlogged","true"),LAVA=state("lava","level","0"),
            DRY=state("oak_trapdoor","waterlogged","false"),PACKED=state("packed_ice"),
            FLOWER=state("cactus_flower"),LILY=state("lily_pad"),SAND=state("sand");
    private record Row(BlockPos p,int plant,int soil,boolean supported,boolean drops,boolean overheadWater){}
    private static Row row(int i,int plant,int soil,boolean supported,boolean drops,boolean overhead){
        return new Row(new BlockPos(COLUMN.x()*16+2+4*(i%4),68,COLUMN.z()*16+2+4*(i/4)),plant,soil,supported,drops,overhead);
    }
    private static final List<Row> ROWS=List.of(
            row(0,FLOWER,CACTUS,true,true,false),row(1,FLOWER,FARMLAND,true,true,false),
            row(2,FLOWER,FENCE,true,true,false),row(3,FLOWER,STONE,true,true,false),
            row(4,FLOWER,LEAVES,false,false,false),row(5,FLOWER,DRY,false,true,false),
            row(6,LILY,ICE,true,true,false),row(7,LILY,BRITTLE,true,true,false),
            row(8,LILY,FROSTED,true,true,false),row(9,LILY,WATER,true,true,false),
            row(10,LILY,FLOW,true,true,false),row(11,LILY,WET,true,true,false),
            row(12,LILY,ICE,true,true,true),row(13,LILY,LAVA,false,true,false),
            row(14,LILY,STONE,false,true,false),row(15,LILY,PACKED,false,false,false));
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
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
    private static void matrix(StockFluidFacts facts)throws Exception{
        int[] support={AIR,CACTUS,FARMLAND,FENCE,LEAVES,ICE,BRITTLE,FROSTED,WATER,FLOW,WET,LAVA,STONE,DRY};
        check(!facts.centerSupport(CACTUS,1)&&!facts.centerSupport(FARMLAND,1)
                &&facts.centerSupport(FENCE,1)&&!facts.sturdy(FENCE,1)&&!facts.collisionFace(FENCE,1)
                &&!facts.centerSupport(LEAVES,1)&&facts.collisionFace(LEAVES,1),"native support contrasts");
        var table=new StringBuilder();
        for(int state=20;state<23;state++)for(int b=0;b<support.length;b++){
            int soil=support[b];int type=R.blockType(soil);
            boolean keep=state==20?LiveSpecialVegetationSupport.cactusSupport(type,()->facts.centerSupport(soil,1)?1:0)==1:
                    LiveSpecialVegetationSupport.lilySupport(type,facts.fluid(soil)==1,state==21);
            table.append(state).append('|').append(b).append('|').append(keep?state:0).append('\n');
        }
        check(digest(table.toString()).equals("2c5c2afd4fe2719253ee110274d7e8a3de3909a4fcf06030bd8a09f6b6758df8"),"native special vegetation matrix");
        var tags=new TreeSet<String>();
        for(int type=0;type<R.blockTypeCount();type++){
            if(LiveSpecialVegetationSupport.cactusSupport(type,()->0)==1)tags.add("cactus|block|"+R.blockName(type));
            if(LiveSpecialVegetationSupport.lilySupport(type,false,true))tags.add("lily|block|"+R.blockName(type));
        }
        check(LiveSpecialVegetationSupport.lilySupport(R.blockType(AIR),true,true),"native water fluid");
        tags.add("lily|fluid|minecraft:water");
        check(tags.size()==6&&digest(String.join("\n",tags)+"\n").equals("6472833af898dc3687718974582b52eb72737cd6a9e98947cc1203534bd70a23"),"native tag rows");
        check(LiveSpecialVegetationSupport.cactusSupport(R.blockType(CACTUS),()->{throw new AssertionError("native override before geometry");})==1,"override short-circuit");
        System.out.println("special vegetation: 42 exact native predicate rows, six exact support tag rows");
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var row:ROWS){
            var p=row.p;
            palette.set(p.x()&15,p.y()&15,p.z()&15,row.plant);
            palette.set(p.x()&15,(p.y()-1)&15,p.z()&15,row.soil);
            if(row.soil==CACTUS)palette.set(p.x()&15,(p.y()-2)&15,p.z()&15,SAND);
            if(row.overheadWater)palette.set(p.x()&15,(p.y()+1)&15,p.z()&15,WATER);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-cactus-lily");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held special vegetation chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();int dropped=0;
                        for(var row:ROWS){
                            var p=row.p;expected(world,p,row.plant);expected(world,down(p),row.soil);
                            owner.stockGameRules().set("block_drops",row.drops?1:0);
                            pubs.drain();published.clear();var side=p.offset(1,0,0);put(world,side,STONE);
                            if(row.supported){
                                expected(world,p,row.plant);
                                check(published.equals(List.of(new Edit(side,3)))&&events(pubs.drain(),p,row.plant)==0,"valid support lateral update "+R.commandText(row.soil));
                                // A fluid in the cell OVER the lily isn't the native mayPlaceOn own-cell check.
                                if(row.overheadWater)expected(world,p.offset(0,1,0),WATER);
                                published.clear();put(world,down(p),row.plant==FLOWER?AIR:STONE);
                                expected(world,p,AIR);
                                check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3))),"native flags3 support break "+published);
                            }else{
                                expected(world,p,AIR);
                                check(published.equals(List.of(new Edit(side,3),new Edit(p,3))),"native invalid saved support lateral break "+published);
                            }
                            check(events(pubs.drain(),p,row.plant)==1,"native exact break event "+p);
                            if(row.drops)dropped++;
                            check(items.views().size()==dropped,"native stock loot suppression "+p);
                        }
                        check(items.views().size()==14,"14 actual drops");
                        int flower=StockItemData.id("minecraft:cactus_flower"),lily=StockItemData.id("minecraft:lily_pad");
                        check(items.views().stream().filter(v->v.stack().item()==flower&&v.stack().count()==1).count()==5,"five cactus flowers");
                        check(items.views().stream().filter(v->v.stack().item()==lily&&v.stack().count()==1).count()==9,"nine lily pads");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold removed "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==14,"physical exact special vegetation drops");
            System.out.println("stock cactus flower/lily pad: 16 physical rows, 11 valid preservations, 16 flags3 natural breaks/events, five flower and nine lily drops, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
