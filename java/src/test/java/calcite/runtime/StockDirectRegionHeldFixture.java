package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Actual held ordinary LivePlayWorld direct block mutation, no player/guest. */
public final class StockDirectRegionHeldFixture implements AutoCloseable {
    private static final String DIM="minecraft:overworld";
    public static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos EDIT=new BlockPos(8,64,8);
    private final TicketedStockWorld.MultiDimension owner;
    private final TicketedStockLevel level;
    private final LiveBlockPublications publications=new LiveBlockPublications();
    private final ArrayList<AutoCloseable> holds=new ArrayList<>();
    private final LivePlayWorld world;
    public static void seed(Path root)throws Exception{
        SavedWorldStartTest.setUp(root);
        var reg=VanillaWorldRegistries.v26_4_1();
        var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
        var plains=new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.biomes().size(),reg.biomes().decode(new StringTag("minecraft:plains")));
        var sections=new ArrayList<Tag>();
        for(int y=-5;y<=20;y++){
            var row=ChunkSectionNbt.create(y).withLight(true,new NibbleLayer(15)).withLight(false,new NibbleLayer(0));
            if(y>=-4&&y<20)row=row.withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),air)
                    .withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),plains);
            sections.add(row.tag());
        }
        var chunk=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(chunk.heightWords(kind)));
        Path folder=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("sections",new ListTag(10,sections));fields.put("Heightmaps",new CompoundTag(heights));
            fields.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
                doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
    }
    public StockDirectRegionHeldFixture(SavedWorldStart save,Path root)throws Exception{
        var registry=VanillaWorldRegistries.v26_4_1();var ticks=SavedChunkTicks.stockOwner();
        var facts=StockFluidFacts.open(Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
        var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),ticks,
                at->{throw new AssertionError("unexpected generation "+at);},
                w->new LiveSimulationHooks(w,true,MovementShapeCatalog.builtin(),facts,ticks,
                        name->registry.blockStates().decode(new StringTag(name)),family->family==1||family==2?family:0,
                        1,2,false,true,false,new Random(42),new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos at,int limit){throw new AssertionError();}
                    public void event(BlockPos at,int type,int data){}
                    public void sound(BlockPos at,String key){}
                    public void blockChanged(BlockPos at){}
                },publications.sink(DIM)),2,2,true,1,1,()->false,ignored->{});
        owner=new TicketedStockWorld.MultiDimension(save,List.of(spec));
        level=owner.level(DIM);world=owner.liveHooks(DIM).orElseThrow().world();
        try{
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)holds.add(level.holdSpawn(new ChunkPos(x,z)));
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            publications.drain();
        }catch(Throwable failure){try{close();}catch(Throwable cleanup){failure.addSuppressed(cleanup);}throw failure;}
    }
    public byte[] authoritative()throws IOException{return authoritative(CENTER);}
    public byte[] authoritative(ChunkPos at)throws IOException{return level.full(at).orElseThrow().document().bytes();}
    public int packets()throws IOException{return publications.drain().size();}
    public void editStone()throws IOException{
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        if(world.state(EDIT).orElseThrow()!=0||world.replace(EDIT,stone).isEmpty()||world.state(EDIT).orElseThrow()!=stone)
            throw new AssertionError("actual ordinary direct stone edit missing");
    }
    /** Same existing ordinary held block mutation for a dry workstation. */
    public void editOrdinary(BlockPos at,String name)throws IOException{
        int state=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(name));
        if(world.state(at).orElseThrow()!=0||world.replace(at,state).isEmpty()||world.state(at).orElseThrow()!=state)
            throw new AssertionError("actual ordinary direct block edit missing "+at+" "+name);
    }
    @Override public void close()throws Exception{
        Exception first=null;
        for(var hold:holds)try{hold.close();}catch(Exception e){if(first==null)first=e;else first.addSuppressed(e);}
        holds.clear();
        try{owner.close();}catch(Exception e){if(first==null)first=e;else first.addSuppressed(e);}
        if(first!=null)throw first;
    }
}
