package calcite.world;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.regex.Pattern;
import java.util.Optional;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** World-level storage/pin.txt. Stock Anvil must not take a provider's lease or retire its journal. */
final class StorageProviderPin {
    private static final Pattern RECORD = Pattern.compile("calcite storage pin\nformat=1\nprovider=([a-z][a-z0-9_-]{0,63})\n"
            +"provider-format=(0|[1-9][0-9]{0,9})\nworld=([0-9a-f]{32})\n");

    private StorageProviderPin() {}

    record Pin(String provider,int format,String world){}
    static void requireAnvil(Path world) throws IOException {
        var existing=read(world);
        if(existing.isPresent())throw new IOException("world requires storage provider "+existing.get().provider()+"; stock Anvil cannot open it");
    }
    static Optional<Pin> read(Path world)throws IOException {
        var dir=world.resolve("storage");
        var file=dir.resolve("pin.txt");
        try {
            if(!Files.readAttributes(dir,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                throw new IOException("expected storage directory: "+dir);
        } catch(NoSuchFileException absent) { return Optional.empty(); }
        try {
            if(!Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("invalid storage pin: "+file);
        } catch(NoSuchFileException absent) { return Optional.empty(); }
        byte[] bytes;
        try(var input=Files.newInputStream(file,NOFOLLOW_LINKS)) { bytes=input.readNBytes(256); }
        var record=RECORD.matcher(new String(bytes,StandardCharsets.US_ASCII));
        if(!record.matches() || Long.parseLong(record.group(2))>0xffffffffL)
            throw new IOException("invalid storage pin: "+file);
        return Optional.of(new Pin(record.group(1),(int)Long.parseLong(record.group(2)),record.group(3)));
    }
}
