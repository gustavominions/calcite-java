package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Bounded exact-target staging for the explicit saved-time owner. No journal or multi-file atomicity. */
final class WorldTimeFiles {
    @FunctionalInterface interface Witness { void published(Path target) throws IOException; }

    record Image(Path path, byte[] bytes, String digest) {
        static Image capture(Path path) throws IOException {
            try {
                if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile())
                    throw new IOException("expected a regular time save file: " + path.getFileName());
                int limit = NbtCodec.DEFAULT_LIMITS.bytes() + 65_536;
                try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
                    var bytes = input.readNBytes(limit + 1);
                    if (bytes.length > limit)
                        throw new IOException("time save input exceeds byte budget: " + path.getFileName());
                    return new Image(path, bytes, SavedWorldWritePlan.digest(bytes));
                }
            } catch (NoSuchFileException missing) {
                if (Files.exists(path, NOFOLLOW_LINKS)) throw missing;
                return new Image(path, null, null);
            }
        }

        void verify() throws IOException {
            if (!Objects.equals(digest, capture(path).digest))
                throw new IOException("time save source changed: " + path.getFileName());
        }
    }

    record Sources(Image level, Image backup, Image clocks) {
        static Sources capture(Path world, Path clocks) throws IOException {
            var level = Image.capture(world.resolve("level.dat"));
            if (level.bytes == null) throw new NoSuchFileException(level.path.toString());
            return new Sources(level, Image.capture(world.resolve("level.dat_old")), Image.capture(clocks));
        }

        void verify() throws IOException {
            level.verify();
            backup.verify();
            clocks.verify();
        }
    }

    /** The dimension border files also contain Calcite's optional local clock banks. */
    record StockSources(Sources global, Map<String,Image> borders) {
        StockSources { borders=Map.copyOf(borders); }
        void verify() throws IOException {
            global.verify();
            for(var image:borders.values()) image.verify();
        }

        private StockSources withStages(List<Stage> stages)throws IOException {
            var expected=new java.util.HashMap<Path,Image>();
            for(var stage:stages)expected.put(stage.target(),stage.image());
            var next=new Sources(expected.getOrDefault(global.level.path(),global.level),
                    expected.getOrDefault(global.backup.path(),global.backup),
                    expected.getOrDefault(global.clocks.path(),global.clocks));
            var nextBorders=new LinkedHashMap<String,Image>();
            borders.forEach((name,image)->nextBorders.put(name,expected.getOrDefault(image.path(),image)));
            return new StockSources(next,nextBorders);
        }
    }

    /** Decode the captured bytes so a later write can retain fields unknown to this server. */
    static NbtCodec.Named document(Image image) throws IOException {
        if(image.bytes==null) throw new NoSuchFileException(image.path.toString());
        byte[] bytes=image.bytes;
        if(bytes.length>=2&&(bytes[0]&255)==31&&(bytes[1]&255)==139) {
            try(var gzip=new GZIPInputStream(new ByteArrayInputStream(bytes))) {
                bytes=gzip.readNBytes(NbtCodec.DEFAULT_LIMITS.bytes()+1);
            }
        }
        if(bytes.length>NbtCodec.DEFAULT_LIMITS.bytes())throw new IOException("time save exceeds NBT byte budget");
        var named=NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
        if(!(named.tag() instanceof CompoundTag))throw new IOException("time save root must be a compound");
        return named;
    }

    private static CompoundTag child(CompoundTag parent,String key)throws IOException {
        if(parent.children().get(key) instanceof CompoundTag c)return c;
        throw new IOException("missing time save compound "+key);
    }

    private static CompoundTag replace(CompoundTag parent,String key,Tag value) {
        var fields=new LinkedHashMap<>(parent.children());
        fields.put(key,value);
        return new CompoundTag(fields);
    }

    private static CompoundTag clockPayload(CompoundTag old,SavedWorldClocks clocks) {
        var fields=new LinkedHashMap<>(old.children());
        clocks.pack().children().forEach((name,value)->{
            var next=(CompoundTag)value;
            Tag oldState=fields.get(name);
            // The loader accepts both vanilla aliases; save the same entry under its canonical key.
            if(oldState==null) {
                String bare=name.substring("minecraft:".length());
                oldState=fields.remove(bare);
                if(oldState==null)oldState=fields.remove(":"+bare);
            }
            if(oldState instanceof CompoundTag prior) {
                var state=new LinkedHashMap<>(prior.children());
                for(String key:List.of("total_ticks","partial_tick","rate","paused"))state.remove(key);
                state.putAll(next.children());
                fields.put(name,new CompoundTag(state));
            }else fields.put(name,value);
        });
        return new CompoundTag(fields);
    }

    /** Publish one completed stock owner snapshot after all sources and encodings are checked. */
    static StockSources writeStock(StockSources source,long gameTime,WorldClockBanks clocks,WorldClockBanks publishedClocks,
                           long lastPlayed,String difficulty,Runnable begins,Witness witness)throws IOException {
        source.verify();
        var levelDoc=document(source.global.level);
        var levelRoot=(CompoundTag)levelDoc.tag();
        var levelFields=new LinkedHashMap<>(child(levelRoot,"Data").children());
        levelFields.put("Time",new calcite.wire.NbtCodec.LongTag(gameTime));
        levelFields.put("LastPlayed",new calcite.wire.NbtCodec.LongTag(lastPlayed));
        levelFields.put("Version",LevelData.currentVersionTag(levelFields.get("Version")));
        levelFields.put("version_history",LevelData.currentHistoryTag(levelFields.get("version_history")));
        levelFields.put("difficulty_settings",LevelData.currentDifficultyTag(levelFields.get("difficulty_settings"),difficulty));
        var level=replace(levelRoot,"Data",new CompoundTag(levelFields));
        var staged=new ArrayList<Stage>();
        try {
            staged.add(Stage.copy(source.global.backup.path,source.global.level.bytes));
            staged.add(Stage.gzip(source.global.level.path,encode(levelDoc.name(),level)));
            // Every native clock step dirties a bank, even when the readings didn't change.
            // Only skip a snapshot we've actually published, not a fresh one with equal readings.
            if(clocks.global().dirty()&&(publishedClocks==null||publishedClocks.global()!=clocks.global())) {
                CompoundTag envelope;
                String name="";
                if(source.global.clocks.bytes!=null) {
                    var doc=document(source.global.clocks);
                    envelope=(CompoundTag)doc.tag();name=doc.name();
                }else envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of())));
                var data=clockPayload(child(envelope,"data"),clocks.global());
                staged.add(Stage.gzip(source.global.clocks.path,encode(name,replace(envelope,"data",data))));
            }
            for(var entry:clocks.overrides().entrySet()) {
                if(!entry.getValue().dirty()||(publishedClocks!=null
                        &&publishedClocks.overrides().get(entry.getKey())==entry.getValue()))continue;
                var image=source.borders.get(entry.getKey());
                if(image==null)throw new IOException("unknown saved clock override "+entry.getKey());
                var doc=document(image);
                var root=(CompoundTag)doc.tag();
                var data=child(root,"data");
                var settings=child(data,"calcite:world_settings");
                var bank=clockPayload(child(settings,"clocks"),entry.getValue());
                var updated=replace(root,"data",replace(data,"calcite:world_settings",replace(settings,"clocks",bank)));
                staged.add(Stage.gzip(image.path,encode(doc.name(),updated)));
            }
            var expected=source.withStages(staged);
            source.verify();
            begins.run();
            for(var stage:staged)stage.publish(witness);
            return expected;
        }finally {
            IOException failure=null;
            for(var stage:staged)try{stage.close();}catch(IOException ex){if(failure==null)failure=ex;else failure.addSuppressed(ex);}
            if(failure!=null)throw failure;
        }
    }

    static void write(Sources source, LevelData data, long lastPlayed, SavedWorldClocks clocks,
                      SavedWorldStart.BeforeWorldTimePublish before, Runnable begins, Witness witness) throws IOException {
        source.verify();
        var levelBytes = encode(new CompoundTag(Map.of("Data", data.write(lastPlayed))));
        byte[] clockBytes = null;
        if (clocks.dirty()) {
            // Match the native SavedFiles root; immutable Map iteration can vary by JVM.
            var envelope = new LinkedHashMap<String,Tag>();
            envelope.put("data", clocks.pack());
            envelope.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
            clockBytes = encode(new CompoundTag(envelope));
        }
        // Finish encoding, temporary files and force before any target is touched.
        try (var backup = Stage.copy(source.backup.path, source.level.bytes);
             var level = Stage.gzip(source.level.path, levelBytes);
             var clock = clockBytes == null ? null : Stage.gzip(source.clocks.path, clockBytes)) {
            source.verify();
            before.run();
            source.verify();
            begins.run();
            backup.publish(witness);
            level.publish(witness);
            if (clock != null) clock.publish(witness);
        }
    }

    static Image writeTicketData(Image source,CompoundTag data,Runnable begins)throws IOException {
        source.verify();
        var doc=document(source);
        var root=(CompoundTag)doc.tag();
        try(var stage=Stage.gzip(source.path(),encode(doc.name(),replace(root,"data",data)))){
            var expected=stage.image();
            source.verify();
            begins.run();
            stage.publish(ignored->{});
            return expected;
        }
    }

    private static byte[] encode(CompoundTag root) throws IOException {
        return encode("",root);
    }

    private static byte[] encode(String name,CompoundTag root)throws IOException {
        var bytes = NbtCodec.writeNamed(new NbtCodec.Named(name, root));
        if (bytes.length > NbtCodec.DEFAULT_LIMITS.bytes()) throw new IOException("time save exceeds NBT byte budget");
        NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
        return bytes;
    }

    private record Stage(Path temporary, Path target) implements AutoCloseable {
        static Stage copy(Path target, byte[] bytes) throws IOException { return stage(target, bytes, false); }
        static Stage gzip(Path target, byte[] bytes) throws IOException { return stage(target, bytes, true); }

        Image image()throws IOException {
            var staged=Image.capture(temporary);
            if(staged.bytes()==null)throw new IOException("staged time save is missing");
            return new Image(target,staged.bytes(),staged.digest());
        }

        private static Stage stage(Path target, byte[] bytes, boolean gzip) throws IOException {
            var tmp = Files.createTempFile(target.getParent(), ".calcite-time-", ".pending");
            try {
                if (gzip) try (var output = new GZIPOutputStream(Files.newOutputStream(tmp))) { output.write(bytes); }
                else Files.write(tmp, bytes);
                try (var file = FileChannel.open(tmp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) { file.force(true); }
                return new Stage(tmp, target);
            } catch (IOException | RuntimeException failure) {
                try { Files.deleteIfExists(tmp); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }

        void publish(Witness witness) throws IOException {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            witness.published(target);
        }

        @Override public void close() throws IOException { Files.deleteIfExists(temporary); }
    }
}
