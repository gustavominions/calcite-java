package calcite.world;

import calcite.wire.NbtCodec;
import calcite.world.PreparedOverworldEnvironment.Weather;
import calcite.world.SavedWorldWeather.Banks;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Weather-only publication under the caller's exclusive saved-world lease. */
public final class StockWeatherPersistence {
    private WorldTimeFiles.Image global;
    private final Map<String,WorldTimeFiles.Image> borders;
    private Banks published;

    private StockWeatherPersistence(WorldTimeFiles.Image global,Map<String,WorldTimeFiles.Image> borders) {
        this.global=global;
        this.borders=new LinkedHashMap<>(borders);
    }

    /** Capture exact source files before handing the world to its owner. */
    public static StockWeatherPersistence capture(Path weather,Map<String,Path> overrideBorders)throws IOException {
        var borders=new LinkedHashMap<String,WorldTimeFiles.Image>();
        for(var entry:overrideBorders.entrySet()) {
            var image=WorldTimeFiles.Image.capture(entry.getValue());
            if(image.bytes()==null)throw new IOException("missing weather override border: "+entry.getKey());
            borders.put(entry.getKey(),image);
        }
        return new StockWeatherPersistence(WorldTimeFiles.Image.capture(weather),borders);
    }

    /**
     * Publish a completed owner snapshot. begins is called immediately before the first move so
     * the lease owner can fence the save if publication fails. Other writers of border files must
     * share the same publication owner and refresh their captured images before the next write.
     */
    public void checkpoint(Banks next,Runnable begins)throws IOException {
        Objects.requireNonNull(next);
        Objects.requireNonNull(begins);
        if(!borders.keySet().equals(next.overrides().keySet()))throw new IOException("weather override ownership changed");
        global.verify();
        for(var image:borders.values())image.verify();
        var globalDoc=global.bytes()==null?Optional.<NbtCodec.Named>empty():Optional.of(WorldTimeFiles.document(global));
        var borderDocs=new LinkedHashMap<String,NbtCodec.Named>();
        for(var entry:borders.entrySet())borderDocs.put(entry.getKey(),WorldTimeFiles.document(entry.getValue()));
        var plan=SavedWorldWeather.plan(globalDoc,borderDocs,next,Optional.ofNullable(published));
        var stages=new ArrayList<Stage>();
        try {
            if(plan.global().isPresent())stages.add(Stage.create(global.path(),plan.global().orElseThrow()));
            for(var entry:plan.borders().entrySet())
                stages.add(Stage.create(borders.get(entry.getKey()).path(),entry.getValue()));
            var replacements=new LinkedHashMap<Path,WorldTimeFiles.Image>();
            for(var stage:stages)replacements.put(stage.target(),stage.image());
            global.verify();
            for(var image:borders.values())image.verify();
            if(!stages.isEmpty())begins.run();
            for(var stage:stages)stage.publish();
            global=replacements.getOrDefault(global.path(),global);
            borders.replaceAll((name,image)->replacements.getOrDefault(image.path(),image));
            published=next;
        } finally {
            IOException failure=null;
            for(var stage:stages)try{stage.close();}catch(IOException ex){if(failure==null)failure=ex;else failure.addSuppressed(ex);}
            if(failure!=null)throw failure;
        }
    }

    private record Stage(Path temporary,Path target) implements AutoCloseable {
        static Stage create(Path target,NbtCodec.Named document)throws IOException {
            byte[] bytes=NbtCodec.writeNamed(document);
            if(bytes.length>NbtCodec.DEFAULT_LIMITS.bytes())throw new IOException("weather save exceeds NBT byte budget");
            NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
            Path temporary=Files.createTempFile(target.getParent(),".calcite-weather-",".pending");
            try {
                try(var output=new GZIPOutputStream(Files.newOutputStream(temporary))){output.write(bytes);}
                try(var file=FileChannel.open(temporary,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){file.force(true);}
                return new Stage(temporary,target);
            } catch(IOException|RuntimeException failure) {
                try{Files.deleteIfExists(temporary);}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        WorldTimeFiles.Image image()throws IOException {
            var staged=WorldTimeFiles.Image.capture(temporary);
            return new WorldTimeFiles.Image(target,staged.bytes(),staged.digest());
        }
        void publish()throws IOException {
            Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }
        @Override public void close()throws IOException {Files.deleteIfExists(temporary);}
    }
}
