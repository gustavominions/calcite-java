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
public final class StockCocoaSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone");
    private static int[] soils(){return new int[]{AIR,state("jungle_log","axis","x"),state("jungle_wood","axis","y"),
        state("stripped_jungle_log","axis","z"),state("stripped_jungle_wood","axis","x"),state("oak_log"),STONE,state("jungle_planks")};}
    private static int cocoa(int age,Direction face){return state("cocoa","age",""+age,"facing",face.name().toLowerCase(Locale.ROOT));}
    private record Row(BlockPos p,int plant,Direction facing,int soil,int count){}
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
        var out=new ArrayList<Row>();int[] soil=soils();for(int i=0;i<12;i++){
            var face=Direction.values()[2+i%4];int age=i/4;out.add(new Row(at(i),cocoa(age,face),face,soil[(i+1)%8],age==2?3:1));
        }
        return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private static void matrix()throws Exception{
        int[] soils=soils();var table=new StringBuilder();var states=new HashSet<Integer>();
        for(int s=20;s<=31;s++){
            var face=Direction.values()[2+(s-20)%4];states.add(cocoa((s-20)/4,face));
            for(var d:Direction.values())for(int b=0;b<soils.length;b++){
                int soil=soils[b];int result=LiveCocoaSupport.invalid(face,d,()->soil)?0:s;
                table.append(s).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('\n');
            }
        }
        check(digest(table.toString()).equals("3f5f898c5e975711590cadfbee27486d880bd74ec8a4f9c89204dff5172987c9"),"native exact cocoa matrix");
        int count=0;var tags=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++){
            if(LiveCocoaSupport.handles(s)){count++;check(states.contains(s),"native cocoa state coverage");}
            if(LiveCocoaSupport.supports(s))tags.add(R.blockName(R.blockType(s)));
        }
        check(count==12&&tags.equals(Set.of("minecraft:jungle_log","minecraft:jungle_wood","minecraft:stripped_jungle_log","minecraft:stripped_jungle_wood")),"native states and authenticated support tag");
        check(!LiveCocoaSupport.invalid(Direction.NORTH,Direction.SOUTH,()->{throw new AssertionError("unnotified support queried");}),"opposite-facing does not recheck cocoa");
        check(!LiveCocoaSupport.invalid(Direction.NORTH,Direction.NORTH,()->-1),"unheld support is unknown");
        System.out.println("stock cocoa support: 576 native exact rows and twelve registered states");
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var row:ROWS){
            var p=row.p;palette.set(p.x()&15,p.y()&15,p.z()&15,row.plant);
            var support=row.facing.move(p);palette.set(support.x()&15,support.y()&15,support.z()&15,row.soil);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix();
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-cocoa-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("held cocoa support chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();int valid=0,invalid=0,beans=0,stacks=0;
                        owner.stockGameRules().set("block_drops",1);
                        for(var row:ROWS){
                            var p=row.p;expected(world,p,row.plant);var support=row.facing.move(p);expected(world,support,row.soil);
                            pubs.drain();published.clear();var side=row.facing.opposite().move(p);put(world,side,STONE);
                            expected(world,p,row.plant);check(published.equals(List.of(new Edit(side,3))),"off-side cocoa shape retention");
                            if(LiveCocoaSupport.supports(row.soil)){
                                valid++;published.clear();var alternate=state("jungle_log","axis","y");put(world,support,alternate);
                                expected(world,p,row.plant);check(published.equals(List.of(new Edit(support,3))),"tag support retention");
                            }else invalid++;
                            published.clear();pubs.drain();put(world,support,row.soil==AIR?STONE:AIR);
                            expected(world,p,AIR);check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1,"native cocoa loss order "+published);
                            beans+=row.count;stacks++;check(items.views().size()==stacks&&items.views().stream().mapToInt(v->v.stack().count()).sum()==beans,"native cocoa count");
                        }
                        check(valid==8&&invalid==4&&beans==20&&stacks==12,"cocoa counts "+valid+"/"+invalid+"/"+beans+"/"+stacks);
                        check(items.views().stream().allMatch(v->v.stack().item()==StockItemData.id("minecraft:cocoa_beans")),"native cocoa bean item");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold cocoa support removal "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==12,"physical twelve cocoa loot stacks");
            System.out.println("stock cocoa support: 12 physical states, 12 off-side retentions, 8 valid tag support replacements, 12 ordered natural break events, 12 stacks/20 cocoa beans, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
