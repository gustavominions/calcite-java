package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Bounded saved-data files within the selected world. */
final class StockCommandFiles {
    private StockCommandFiles() {}
    static Path directory(Path world)throws IOException {
        Path root=world.toAbsolutePath().normalize();
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))throw new IOException("invalid world directory");
        Path data=root.resolve("data"),minecraft=data.resolve("minecraft");
        for(Path path:new Path[]{data,minecraft}) {
            if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(path);
            if(!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("invalid saved data directory");
        }
        return minecraft;
    }
    static CompoundTag read(Path path)throws IOException {
        if(!Files.exists(path,LinkOption.NOFOLLOW_LINKS))return new CompoundTag(Map.of());
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("invalid saved data file");
        try(var in=new GZIPInputStream(Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS))) {
            byte[] bytes=in.readNBytes(NbtCodec.DEFAULT_LIMITS.bytes()+1);
            if(bytes.length>NbtCodec.DEFAULT_LIMITS.bytes())throw new IOException("saved data exceeds NBT budget");
            if(!(NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS).tag() instanceof CompoundTag root))
                throw new IOException("invalid saved data root");
            return root;
        }
    }
    static void write(Path path,CompoundTag root)throws IOException {
        byte[] bytes=NbtCodec.writeNamed(new Named("",root));
        if(bytes.length>NbtCodec.DEFAULT_LIMITS.bytes())throw new IOException("saved data exceeds NBT budget");
        Path stage=Files.createTempFile(path.getParent(),".command-",".tmp");
        try {
            try(var out=new GZIPOutputStream(Files.newOutputStream(stage))){out.write(bytes);}
            try{Files.move(stage,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(java.nio.file.AtomicMoveNotSupportedException unsupported){
                Files.move(stage,path,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {Files.deleteIfExists(stage);}
    }
    static CompoundTag root(CompoundTag data) {
        return new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",data));
    }
}
