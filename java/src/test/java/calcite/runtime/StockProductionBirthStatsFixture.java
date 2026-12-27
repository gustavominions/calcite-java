package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Physical stock parent rows and actual cold birth receipt used by the encrypted fixture. */
public final class StockProductionBirthStatsFixture {
    public static final UUID A=new UUID(1806,901),B=new UUID(1806,902);
    public static final String OVER="minecraft:overworld",DIM="minecraft:the_nether";
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag cow(boolean first){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:cow"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(1806,first?903:904)));
        f.put("Pos",vec(first?6.5:8.5,64,8.5));f.put("Motion",vec(0,0,0));
        f.put("NoAI",new ByteTag((byte)(first?0:1)));f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Age",new IntTag(0));f.put("InLove",new IntTag(600));f.put("Health",new FloatTag(10));
        f.put("LoveCause",LiveItemEntities.uuidTag(first?A:B));return new CompoundTag(f);
    }
    public static void prepare(Path root)throws Exception{
        for(String dim:List.of(OVER,DIM)){
            var dir=root.resolve("dimensions/minecraft/"+dim.substring(10));Files.createDirectories(dir.resolve("region"));
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            int floor=REG.blockStates().decode(new StringTag(dim.equals(OVER)?"minecraft:stone":"minecraft:netherrack"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)palette.set(x,15,z,floor);
            var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
            for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,dim.equals(OVER)?-4:0).withSection(section);
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(0,List.of()));
                try(var region=AnvilRegionFile.open(dir.resolve("region"),at.regionX(),at.regionZ(),false)){
                    doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,1);
                }
            }
        }
        new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).initializeIfAbsent(C,List.of(cow(true),cow(false)),0,()->{});
        var stats=new PlayerStatisticsFiles(root);
        var a=new PlayerStatistics(false);a.set("minecraft:custom","minecraft:animals_bred",7);stats.save(A,a);
        var b=new PlayerStatistics(false);b.set("minecraft:custom","minecraft:animals_bred",13);stats.save(B,b);
    }
    public static boolean held(PreparedCohortService.TicketedWorld owner){
        try{var level=owner.level(DIM);for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
            if(!level.fullResident(new ChunkPos(x,z))||!level.blocksTicking(new ChunkPos(x,z)))return false;
            return true;
        }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    public static long babies(PreparedCohortService.TicketedWorld owner){
        try{return owner.liveItems(DIM).orElseThrow().mobViews().stream().filter(LiveResidentMobs.View::baby).count();}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    public static void verify(Path root,boolean preferred)throws Exception{
        var disk=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities"));var rows=disk.read(C).entities();
        long children=rows.stream().filter(r->r.children().get("id").equals(new StringTag("minecraft:cow"))&&r.children().get("Age") instanceof IntTag age&&age.value()<0).count();
        if(children!=1)throw new AssertionError("expected exactly one durable stock child, got "+children);
        var stats=new PlayerStatisticsFiles(root);
        int a=stats.load(A,false).orElseThrow().value("minecraft:custom","minecraft:animals_bred");
        int b=stats.load(B,false).orElseThrow().value("minecraft:custom","minecraft:animals_bred");
        if(a!=(preferred?8:7)||b!=(preferred?13:14))throw new AssertionError("cold saved native cause: "+a+"/"+b);
    }
}
