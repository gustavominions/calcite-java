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
public final class StockConcreteContactOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),WATER=state("water","level","0"),FLOW=state("water","level","4"),
            WET_FENCE=state("oak_fence","waterlogged","true"),WET_BOTTOM=state("stone_slab","type","bottom","waterlogged","true"),WET_TOP=state("stone_slab","type","top","waterlogged","true"),LAVA=state("lava","level","0");
    private static final List<String> COLORS=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black");
    private record Row(BlockPos p,int powder,int solid,int mode){}
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+2+4*(i%4),68,COLUMN.z()*16+2+4*(i/4));}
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
        var out=new ArrayList<Row>();for(int i=0;i<COLORS.size();i++)out.add(new Row(at(i),state(COLORS.get(i)+"_concrete_powder"),state(COLORS.get(i)+"_concrete"),i%8));return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private static void matrix(StockFluidFacts facts)throws Exception{
        var table=new StringBuilder();int count=0;
        for(int i=0;i<16;i++){
            var row=ROWS.get(i);check(LiveConcreteContact.concrete(row.powder)==row.solid,"exact color mapping");
            for(int mask=0;mask<1024;mask++)for(int below=0;below<=1;below++){
                final int m=mask;boolean touch=LiveConcreteContact.touchesWater(d->{if(d==Direction.DOWN)throw new AssertionError("native never reads below");int v=m>>((d.ordinal()-1)*2)&3;return v==1||v==3?1:0;});
                table.append(20+i).append('|').append(mask).append('|').append(below).append('|').append((touch?120:20)+i).append('\n');
            }
        }
        check(digest(table.toString()).equals("74446b10df3da97ef78b6bad4d9b38579d2f5a65f82504c76413778e1ec712f8"),"32768 exact native wet-contact rows");
        for(int s=0;s<R.blockStates().size();s++)if(LiveConcreteContact.handles(s))count++;
        check(count==16&&facts.fluid(WET_BOTTOM)==1&&facts.sturdy(WET_BOTTOM,Direction.DOWN.ordinal())&&!facts.sturdy(WET_TOP,Direction.DOWN.ordinal()),"stock 16 colors and real sturdy water face contrast");
        check(LiveConcreteContact.touchesWater(d->{if(d!=Direction.UP)throw new AssertionError("short circuit");return 1;}),"native upward first");
        System.out.println("stock concrete contact: 32768 exact wet-branch rows, sixteen color pairs");
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var row:ROWS){var p=row.p;palette.set(p.x()&15,p.y()&15,p.z()&15,row.powder);palette.set(p.x()&15,(p.y()-1)&15,p.z()&15,STONE);}
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-concrete-contact");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held concrete contact chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();int count=0,negative=0;
                        for(var row:ROWS){
                            var p=row.p;expected(world,p,row.powder);pubs.drain();published.clear();
                            Direction touch=Direction.values()[1+row.mode%5];int liquid=switch(row.mode){case 1->FLOW;case 2->WET_FENCE;case 3->WET_BOTTOM;case 7->WET_TOP;default->WATER;};
                            if(row.mode==5){var below=Direction.DOWN.move(p);put(world,below,WATER);expected(world,p,row.powder);check(published.equals(List.of(new Edit(below,3))),"below native ignored");negative++;published.clear();}
                            if(row.mode==6){var above=Direction.UP.move(p);put(world,above,WET_BOTTOM);expected(world,p,row.powder);check(published.equals(List.of(new Edit(above,3))),"sturdy wet bottom face blocks hardening");negative++;published.clear();touch=Direction.UP;liquid=WET_TOP;}
                            if(row.mode==7){var side=Direction.EAST.move(p);put(world,side,LAVA);expected(world,p,row.powder);check(published.equals(List.of(new Edit(side,3))),"non-water lava ignored");negative++;published.clear();touch=Direction.UP;}
                            var neighbor=touch.move(p);put(world,neighbor,liquid);expected(world,p,row.solid);
                            check(published.equals(List.of(new Edit(neighbor,3),new Edit(p,2)))&&events(pubs.drain(),p,row.powder)==0,"native flags2 conversion "+row+" "+published);count++;
                        }
                        check(count==16&&negative==6&&items.views().isEmpty(),"six negative contacts and sixteen conversions; no loot");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.solid,"cold concrete contact conversion "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"no concrete conversion loot");
            System.out.println("stock concrete contact: 16 physical color conversions flags2, six negative contacts (below water, occluded wet face, lava), no loot/events, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
