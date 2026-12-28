package calcite.world;

// Native source: Network.prepare_anvil_world/load_dynamic_saved and DynamicDimensions.build (0a957126).
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Detached result of opening the explicit seed form of an existing host-managed Anvil world.
 * This is a cold preparation cut, not a live world handle, an ABI binding or permission to save. */
record ManagedAnvilRealm(StockWorldGeneration generation, Optional<SavedWorldClocks.Clock> clock,
        boolean running, Optional<PreparedOverworldEnvironment.Weather> weather,
        String difficulty, boolean pvp, boolean spawning, StockGameRules.Snapshot globalRules) {
    static void checkIdentity(String owner,String id)throws IOException {
        if(owner==null||!owner.matches("[a-z][a-z0-9_-]{0,63}")||owner.equals("minecraft")||owner.equals("calcite")
                ||id==null||id.length()>256||!id.startsWith(owner+":"))throw new IOException("invalid managed realm owner");
        for(String p:id.substring(owner.length()+1).split("/",-1))
            if(!p.matches("[a-z0-9_-][a-z0-9_.-]*")||p.endsWith("."))
                throw new IOException("invalid managed realm path");
    }

    private static BasicFileAttributes stat(Path path)throws IOException {
        return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
    }
    private static void absent(Path p)throws IOException {
        try{stat(p);}catch(NoSuchFileException ok){return;}throw new IOException("unsupported pending or provider storage: "+p.getFileName());
    }
    static CompoundTag verify(Path root,Path dir,CompoundTag expected)throws IOException {
        if(expected==null||!expected.children().keySet().equals(Set.of("dimension_type","generator","seed"))
                ||!(expected.children().get("seed") instanceof LongTag)
                ||!(expected.children().get("dimension_type") instanceof StringTag)
                ||!(expected.children().get("generator") instanceof StringTag))
            throw new IOException("requires an explicit seed, generator and dimension type");
        // Do not run native recovery, follow a provider, or open an incomplete directory.
        absent(root.resolve(".calcite-world-ops"));
        absent(dir.resolve("storage"));
        if(!stat(dir.resolve("calcite-world-managed")).isRegularFile())throw new IOException("not a managed Anvil world");
        for(String leaf:List.of("region","entities","poi"))if(!stat(dir.resolve(leaf)).isDirectory())
            throw new IOException("not a completed Anvil directory");
        var file=dir.resolve("calcite-world.dat");
        var attrs=stat(file);
        if(!attrs.isRegularFile()||attrs.size()>65536)throw new IOException("invalid calcite-world.dat");
        var found=NbtCodec.readCompressedNamed(Files.newInputStream(file,NOFOLLOW_LINKS),
                new NbtCodec.Limits(16,256,65536,256)).tag();
        if(!expected.equals(found))throw new IOException("managed world settings differ");
        return (CompoundTag)found;
    }

    static StockWorldGeneration generation(String name,CompoundTag metadata,SavedChunkFeed.Dimension bounds,
            boolean structures,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets)throws IOException {
        var fields=metadata.children();
        String noise=((StringTag)fields.get("generator")).value();
        if(noise.equals("minecraft:noise")||noise.equals("minecraft:normal"))noise="minecraft:overworld";
        if(!Set.of("minecraft:overworld","minecraft:large_biomes","minecraft:amplified","minecraft:nether","minecraft:end").contains(noise))
            throw new IOException("unknown or unsupported managed noise generator: "+noise);
        var source=noise.equals("minecraft:end")?new CompoundTag(Map.of("type",new StringTag("minecraft:the_end"))):
                new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(
                        noise.equals("minecraft:nether")?"minecraft:nether":"minecraft:overworld")));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(noise),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",fields.get("dimension_type"),"generator",gen));
        var settings=new CompoundTag(Map.of("seed",fields.get("seed"),"generate_structures",new ByteTag((byte)(structures?1:0)),
                "dimensions",new CompoundTag(Map.of(name,stem))));
        return StockWorldGeneration.open(settings,name,surfaces,carvers,facts,assets,bounds);
    }

    static ManagedAnvilRealm load(StockWorldGeneration generation,SavedWorldStart.Realm base,CompoundTag local,
            SavedWorldStart.StockClockStart start,SavedWorldStart.StockWeatherStart weather,StockGameRules rules)throws IOException {
        var fields=local.children();var clocks=start.clocks().global();
        if(fields.containsKey("clocks")){
            if(!(fields.get("clocks") instanceof CompoundTag c))throw new IOException("invalid local clock bank");
            try{clocks=SavedWorldClocks.load(Optional.of(c));}catch(IllegalArgumentException e){throw new IOException("invalid local clocks",e);}
        }
        var clock=clocks.clocks().stream().filter(c->c.name().equals(base.type())).findFirst();
        var sky=base.bounds().hasSky()&&!base.ceiling()&&!base.type().equals("minecraft:the_end");
        var wet=sky?Optional.of(fields.containsKey("weather")?SavedWorldWeather.load(fields.get("weather")):weather.shared()):Optional.<PreparedOverworldEnvironment.Weather>empty();
        var difficulty=start.metadata().difficulty();
        var id=ChunkSidecarNbt.number(fields.get("difficulty"));
        String effective=id!=null&&id.intValue()>=0&&id.intValue()<=3?
                List.of("peaceful","easy","normal","hard").get(id.intValue()):difficulty.name();
        var pvp=ChunkSidecarNbt.number(fields.get("pvp"));var spawn=ChunkSidecarNbt.number(fields.get("spawning"));
        return new ManagedAnvilRealm(generation,clock,clock.isPresent()&&!clock.get().paused()&&rules.flag("advance_time"),wet,effective,
                pvp==null?rules.flag("pvp"):pvp.doubleValue()!=0,spawn==null?rules.flag("spawn_mobs"):spawn.doubleValue()!=0,rules.snapshot());
    }
}
